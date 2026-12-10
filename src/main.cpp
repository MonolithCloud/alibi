#include <QFont>
#include <QFontDatabase>
#include <QApplication>
#include <QIcon>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQmlError>
#include <QQuickStyle>
#include <QUrl>
#include <QWindow>
#include <QFile>
#include <QKeySequence>
#include <QQuickWindow>
#include <QTimer>
#include <QFileInfo>
#include <QSettings>

#include "backend.h"
#include "cli.h"
#include "portalfilepicker.h"
#include "systemtheme.h"
#include "translator.h"
#include "syncprovider.h"
#include "vault.h"
#include "tablist.h"
#include "outline.h"

int main(int argc, char *argv[]) {
    // Answered before the application exists, so it needs no display.
    if (const std::optional<int> exitCode = Cli::handleArguments(argc, argv))
        return *exitCode;

    QApplication app(argc, argv);
    app.setApplicationName(QStringLiteral("alibi"));
    app.setDesktopFileName(QStringLiteral("alibi"));
    app.setWindowIcon(QIcon::fromTheme(QStringLiteral("alibi")));

    QFontDatabase::addApplicationFont(QStringLiteral(":/fonts/IBMPlexMono-Regular.ttf"));
    QFontDatabase::addApplicationFont(QStringLiteral(":/fonts/IBMPlexMono-Italic.ttf"));
    QFontDatabase::addApplicationFont(QStringLiteral(":/fonts/IBMPlexMono-Bold.ttf"));
    QFontDatabase::addApplicationFont(QStringLiteral(":/fonts/IBMPlexMono-BoldItalic.ttf"));
    app.setOrganizationName(QStringLiteral("Omacom"));
    app.setOrganizationDomain(QStringLiteral("omacom.io"));

    QQuickStyle::setStyle(QStringLiteral("Material"));

    // Installed before anything is translated, and every qsTr() binding is
    // re-evaluated when the Omarchy language changes.
    Translator translator;
    app.installTranslator(&translator);

    Backend backend(&app);
    PortalFilePicker filePicker(&app);
    SystemTheme systemTheme(&app);
    backend.setDarkMode(systemTheme.darkMode());
    QObject::connect(&systemTheme, &SystemTheme::darkModeChanged, &backend,
                     &Backend::setDarkMode);

    // Carry the text scale into the default font, so the chrome that inherits
    // it (dialog titles, buttons) grows along with the writing area.
    const QFont interfaceFont(QStringLiteral("IBM Plex Mono"));
    const qreal basePointSize = interfaceFont.pointSizeF() > 0
        ? interfaceFont.pointSizeF()
        : app.font().pointSizeF();
    const int basePixelSize = interfaceFont.pixelSize() > 0
        ? interfaceFont.pixelSize()
        : app.font().pixelSize();
    const auto applyInterfaceFont = [&app, interfaceFont, basePointSize, basePixelSize](qreal textScale) {
        QFont scaled = interfaceFont;
        if (basePointSize > 0)
            scaled.setPointSizeF(basePointSize * textScale);
        else if (basePixelSize > 0)
            scaled.setPixelSize(qMax(1, qRound(basePixelSize * textScale)));
        else
            scaled.setPointSizeF(10.0 * textScale);
        app.setFont(scaled);
    };

    // The desktop sets the baseline; the backend folds the user's own text
    // size into it and reports the total.
    backend.setDesktopTextScale(systemTheme.textScale());
    applyInterfaceFont(backend.textScale());
    QObject::connect(&systemTheme, &SystemTheme::textScaleChanged, &backend,
                     &Backend::setDesktopTextScale);
    QObject::connect(&backend, &Backend::textScaleChanged, &app,
                     [&backend, applyInterfaceFont]() {
        applyInterfaceFont(backend.textScale());
    });

    QQmlApplicationEngine engine;
    QObject::connect(&engine, &QQmlApplicationEngine::warnings, &app,
                     [](const QList<QQmlError> &warnings) {
        for (const QQmlError &warning : warnings)
            qWarning().noquote() << warning.toString();
    });
    QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
    QObject::connect(&translator, &Translator::changed, &backend, &Backend::retranslate);
    engine.rootContext()->setContextProperty(QStringLiteral("translator"), &translator);
    engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
    engine.rootContext()->setContextProperty(QStringLiteral("filePicker"), &filePicker);

    // Alibi: the vault every note lives in, kept in sync by Syncthing. The
    // sync tool sits behind SyncProvider, so it can be swapped here alone.
    SyncthingProvider sync(&app);
    Vault vault(&sync, &app);
    const QString vaultPathSetting = QStringLiteral("vault/path");
    // ALIBI_VAULT points one run at another vault (a demo, a screenshot)
    // without touching the saved choice.
    const QString vaultOverride = qEnvironmentVariable("ALIBI_VAULT");
    vault.setPath(!vaultOverride.isEmpty() ? vaultOverride
                                           : QSettings().value(vaultPathSetting, Vault::defaultPath()).toString());
    // Whether the vault is in sync with the other devices, for the footer.
    sync.setFolder(vault.path());
    QObject::connect(&vault, &Vault::pathChanged, &sync, [&sync, &vault] { sync.setFolder(vault.path()); });
    engine.rootContext()->setContextProperty(QStringLiteral("sync"), &sync);
    QObject::connect(&backend, &Backend::aboutToDiscard, &vault, &Vault::backup);
    QObject::connect(&vault, &Vault::failed, &backend, &Backend::setStatus);
    engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
    // The open tabs, as they were at the last quit. The window loads the one
    // in front once it is up, unless a recovered draft is already there.
    TabList tabs(&app);
    tabs.load();
    engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
    Outline outline(&app);
    engine.rootContext()->setContextProperty(QStringLiteral("outline"), &outline);

    engine.load(QUrl(QStringLiteral("qrc:/Main.qml")));
    if (engine.rootObjects().isEmpty()) {
        qCritical() << "Could not load the Alibi interface; resource available:"
                    << QFile::exists(QStringLiteral(":/Main.qml"));
        return -1;
    }

    backend.setParentWindow(qobject_cast<QWindow *>(engine.rootObjects().constFirst()));

    const QStringList args = app.arguments();
    if (args.size() > 1) {
        // The window puts whatever the editor opens into a tab of its own.
        backend.openOrStartFile(QUrl::fromLocalFile(args.at(1)));
    } else if (!backend.modified()) {
        QMetaObject::invokeMethod(engine.rootObjects().constFirst(), "loadCurrentTab");
    }

    // `omarchy agent look app` runs the app offscreen with these set, to see
    // the window without a display: size it to OMARCHY_LOOK_SIZE when given,
    // press the keys in OMARCHY_LOOK_KEYS through the window's Shortcuts,
    // save it once it has settled, and quit. (From the omarchy-make-app
    // template; Omawrite doesn't carry it.)
    if (const QString shot = qEnvironmentVariable("OMARCHY_LOOK_SCREENSHOT"); !shot.isEmpty()) {
        const QStringList size = qEnvironmentVariable("OMARCHY_LOOK_SIZE").split(QLatin1Char('x'));
        if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()); window && size.size() == 2)
            window->resize(size[0].toInt(), size[1].toInt());
        const QStringList keys = qEnvironmentVariable("OMARCHY_LOOK_KEYS").split(QLatin1Char(' '), Qt::SkipEmptyParts);
        for (int i = 0; i < keys.size(); ++i) {
            QTimer::singleShot(800 + i * 300, &app, [&engine, key = QKeySequence(keys[i])] {
                for (QObject *shortcut : engine.rootObjects().constFirst()->findChildren<QObject *>()) {
                    if (qstrcmp(shortcut->metaObject()->className(), "QQuickShortcut") == 0
                        && shortcut->property("enabled").toBool()
                        && (QKeySequence(shortcut->property("sequence").toString()) == key
                            || shortcut->property("sequences").toStringList().contains(key.toString()))) {
                        QMetaObject::invokeMethod(shortcut, "activated");
                        break;
                    }
                }
            });
        }
        const int delay = qEnvironmentVariableIsSet("OMARCHY_LOOK_DELAY_MS") ? qEnvironmentVariableIntValue("OMARCHY_LOOK_DELAY_MS") : 1500;
        QTimer::singleShot(800 + keys.size() * 300 + delay, &app, [&engine, shot] {
            if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()))
                window->grabWindow().save(shot);
            QCoreApplication::quit();
        });
    }

    return app.exec();
}
