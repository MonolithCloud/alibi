#include <functional>
// Alibi's own tests: the vault, the sync provider, and the window with a
// vault in it. Omawrite's tests stay in alibi_tests.cpp, unchanged as far as
// possible, so upstream changes to them merge cleanly.

#include <QClipboard>
#include <QDir>
#include <QGuiApplication>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTcpServer>
#include <QTcpSocket>
#include <QFile>
#include <QQmlComponent>
#include <QQmlContext>
#include <QQmlEngine>
#include <QQuickItem>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest>
#include <QJSEngine>
#include "markdownhighlighter.h"
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMimeData>
#include <QStyleHints>

#include "backend.h"
#include "theme.h"
#include "syncprovider.h"
#include "tablist.h"
#include "outline.h"
#include "vault.h"

namespace {

bool write(const QString &path, const QByteArray &contents) {
    QDir().mkpath(QFileInfo(path).absolutePath());
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(contents) == contents.size();
}

QByteArray read(const QString &path) {
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

// The rows as "name@depth", which reads like the tree it shows.
QStringList rows(const Vault &vault) {
    QStringList out;
    for (const Vault::Entry &entry : vault.entries())
        out << QStringLiteral("%1@%2").arg(entry.name).arg(entry.depth);
    return out;
}

// Just enough of Syncthing's REST API for SyncthingProvider: fixed answers
// that a test changes, and an event stream that answers when told to.
class FakeSyncthing : public QObject {
public:
    QJsonObject folder{{QStringLiteral("state"), QStringLiteral("idle")}};
    QJsonObject connections{{QStringLiteral("connections"), QJsonObject{}}};
    double completion = 100;
    QTcpServer server;
    QList<QTcpSocket *> waiting;
    int nextEvent = 1;

    FakeSyncthing() {
        server.listen(QHostAddress::LocalHost);
        connect(&server, &QTcpServer::newConnection, this, [this] {
            while (QTcpSocket *socket = server.nextPendingConnection())
                connect(socket, &QTcpSocket::readyRead, this, [this, socket] { answer(socket); });
        });
    }

    // Wakes the event stream, as a change in Syncthing would.
    void happen() {
        const QList<QTcpSocket *> sockets = waiting;
        waiting.clear();
        for (QTcpSocket *socket : sockets)
            reply(socket, QByteArrayLiteral("[{\"id\":") + QByteArray::number(nextEvent++)
                              + QByteArrayLiteral(",\"type\":\"StateChanged\"}]"));
    }

private:
    void answer(QTcpSocket *socket) {
        const QByteArray request = socket->readAll();
        // Header names are case-insensitive, and Qt writes this one "X-Api-Key".
        if (!request.toLower().contains("x-api-key: key")) {
            reply(socket, "{}", "403 Forbidden");
            return;
        }
        const QByteArray path = request.split(' ').value(1);
        if (path.startsWith("/rest/system/status"))
            reply(socket, "{\"myID\":\"ME\"}");
        else if (path.startsWith("/rest/db/status"))
            reply(socket, QJsonDocument(folder).toJson());
        else if (path.startsWith("/rest/system/connections"))
            reply(socket, QJsonDocument(connections).toJson());
        else if (path.startsWith("/rest/db/completion"))
            reply(socket, QJsonDocument(QJsonObject{{QStringLiteral("completion"), completion}}).toJson());
        else if (path.startsWith("/rest/events"))
            waiting << socket;
        else
            reply(socket, "{}", "404 Not Found");
    }

    static void reply(QTcpSocket *socket, const QByteArray &body, const QByteArray &status = "200 OK") {
        socket->write("HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: "
                      + QByteArray::number(body.size()) + "\r\nConnection: close\r\n\r\n" + body);
        socket->disconnectFromHost();
    }
};

QString syncthingConfig(const QString &directory, quint16 port, const QString &folder) {
    const QString path = directory + QStringLiteral("/config.xml");
    write(path, QStringLiteral("<configuration version=\"37\">\n"
                               "  <folder id=\"notes\" label=\"Notes\" path=\"%1\" type=\"sendreceive\">\n"
                               "    <device id=\"ME\" introducedBy=\"\"></device>\n"
                               "    <device id=\"PHONE\" introducedBy=\"\"></device>\n"
                               "  </folder>\n"
                               "  <folder id=\"other\" path=\"/elsewhere\"><device id=\"TABLET\"></device></folder>\n"
                               "  <device id=\"ME\" name=\"laptop\"></device>\n"
                               "  <device id=\"PHONE\" name=\"Phone\"></device>\n"
                               "  <device id=\"TABLET\" name=\"Tablet\"></device>\n"
                               "  <gui enabled=\"true\" tls=\"false\">\n"
                               "    <address>127.0.0.1:%2</address>\n"
                               "    <metricsWithoutAuth>false</metricsWithoutAuth>\n"
                               "    <apikey>key</apikey>\n"
                               "    <theme>default</theme>\n"
                               "  </gui>\n"
                               "  <defaults><folder id=\"\" path=\"%1\"><device id=\"X\"></device></folder></defaults>\n"
                               "</configuration>\n")
                    .arg(folder)
                    .arg(port)
                    .toUtf8());
    return path;
}

} // namespace

// Types text into a window one key at a time, as QTest::keyClicks does for
// widgets.
static void typeIn(QWindow *window, const QString &text) {
    for (const QChar character : text)
        QTest::keyClick(window, character.toLatin1());
}

class VaultTest : public QObject {
    Q_OBJECT

private slots:
    // The writing helpers answer the cases the Android port is held to
    // (tests/vectors/editing.json; android/.../EditingTest.kt), so a change
    // to either shows up in both. New cases: tests/vectors/fill-expected.mjs.
    // The inline Markdown parser answers the cases the Android port is held to
    // (tests/vectors/markup.json; android/.../MarkupTest.kt). With
    // ALIBI_FILL_VECTORS=1 it writes its answers in instead: read the diff.
    void markupVectors() {
        QFile vectors(QFINDTESTDATA("vectors/markup.json"));
        QVERIFY(vectors.open(QIODevice::ReadOnly));
        QJsonArray cases = QJsonDocument::fromJson(vectors.readAll()).array();
        vectors.close();
        QVERIFY(cases.size() > 20);
        const auto span = [](const MarkdownHighlighter::Span &s) { return QJsonArray{s.start, s.length}; };
        static const char *kinds[] = {"Bold", "Italic", "Strikethrough", "Link", "WikiLink"};
        const bool fill = qEnvironmentVariableIntValue("ALIBI_FILL_VECTORS") == 1;
        for (int i = 0; i < cases.size(); ++i) {
            QJsonObject c = cases.at(i).toObject();
            const QString text = c.value(QStringLiteral("text")).toString();
            QJsonArray code, items;
            for (const auto &s : MarkdownHighlighter::codeSpans(text))
                code.append(span(s));
            for (const auto &item : MarkdownHighlighter::inlineMarkup(text))
                items.append(QJsonObject{{QStringLiteral("kind"), QLatin1String(kinds[int(item.kind)])},
                                         {QStringLiteral("content"), span(item.content)},
                                         {QStringLiteral("markers"), QJsonArray{span(item.markers[0]), span(item.markers[1])}},
                                         {QStringLiteral("destination"), span(item.destination)}});
            const QJsonObject out{{QStringLiteral("code"), code}, {QStringLiteral("items"), items}};
            if (fill) {
                c.insert(QStringLiteral("out"), out);
                cases.replace(i, c);
            } else {
                QVERIFY2(c.value(QStringLiteral("out")).toObject() == out,
                         qPrintable(text + QStringLiteral(": got ")
                                    + QString::fromUtf8(QJsonDocument(out).toJson(QJsonDocument::Compact))));
            }
        }
        if (fill) {
            QVERIFY(vectors.open(QIODevice::WriteOnly | QIODevice::Truncate));
            QByteArray json = "[\n";
            for (int i = 0; i < cases.size(); ++i)
                json += "  " + QJsonDocument(cases.at(i).toObject()).toJson(QJsonDocument::Compact)
                    + (i + 1 < cases.size() ? ",\n" : "\n");
            vectors.write(json + "]\n");
        }
    }

    // The desktop's palette rides along in the vault for the phone, written
    // only when it changed (so Syncthing has nothing to send otherwise).
    void sharesThePalette() {
        QTemporaryDir dir;
        QVERIFY(dir.isValid());
        const QString vaultPath = dir.filePath(QStringLiteral("vault"));
        QVERIFY(QDir().mkpath(vaultPath));
        const QString colors = dir.filePath(QStringLiteral("colors.toml"));
        const auto writeColors = [&](const QByteArray &text) {
            QFile file(colors);
            QVERIFY(file.open(QIODevice::WriteOnly));
            file.write(text);
        };
        writeColors("accent = \"#7d82d9\"\n");
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(vaultPath);
        vault.sharePalette(colors, 6);
        QFile shared(QDir(vaultPath).filePath(QStringLiteral(".alibi-theme.toml")));
        QVERIFY(shared.open(QIODevice::ReadOnly));
        QCOMPARE(shared.readAll(), QByteArray("accent = \"#7d82d9\"\n\n"
            "# Shared by Alibi: the desktop's window rounding, for the phone's corners.\nalibi_rounding = 6\n"));
        shared.close();
        const QDateTime first = QFileInfo(shared).lastModified();
        QTest::qWait(20);
        vault.sharePalette(colors, 6);
        QCOMPARE(QFileInfo(shared).lastModified(), first);
        writeColors("accent = \"#ff0000\"\n");
        vault.sharePalette(colors, 0);
        QVERIFY(shared.open(QIODevice::ReadOnly));
        QVERIFY(shared.readAll().startsWith("accent = \"#ff0000\"\n"));
        // Hidden, so the tree leaves it out.
        for (int row = 0; row < vault.rowCount(); ++row)
            QVERIFY(!vault.data(vault.index(row), Qt::DisplayRole).toString().startsWith(QLatin1Char('.')));
    }

    void editingVectors() {
        QFile source(QFINDTESTDATA("../src/AlibiEditing.js"));
        QFile vectors(QFINDTESTDATA("vectors/editing.json"));
        QVERIFY(source.open(QIODevice::ReadOnly));
        QVERIFY(vectors.open(QIODevice::ReadOnly));
        QJSEngine engine;
        const QString code = QString::fromUtf8(source.readAll()).remove(QStringLiteral(".pragma library"));
        const QJSValue loaded = engine.evaluate(code);
        QVERIFY2(!loaded.isError(), qPrintable(loaded.toString()));
        // toggleWrap, through the stand-in editor the cases share.
        for (const char *extra : {"../src/EditorMutations.js", "vectors/toggle-wrap-on.js"}) {
            QFile file(QFINDTESTDATA(extra));
            QVERIFY(file.open(QIODevice::ReadOnly));
            const QJSValue more = engine.evaluate(QString::fromUtf8(file.readAll()).remove(QStringLiteral(".pragma library")));
            QVERIFY2(!more.isError(), qPrintable(more.toString()));
        }
        const QJSValue json = engine.globalObject().property(QStringLiteral("JSON"));
        const QJsonArray cases = QJsonDocument::fromJson(vectors.readAll()).array();
        QVERIFY(cases.size() > 50);
        for (const QJsonValue &value : cases) {
            const QJsonObject c = value.toObject();
            const QString fn = c.value(QStringLiteral("fn")).toString();
            QJSValueList args;
            for (const QJsonValue &arg : c.value(QStringLiteral("args")).toArray())
                args << engine.toScriptValue(arg.toVariant());
            const QJSValue result = engine.globalObject().property(fn).call(args);
            QVERIFY2(!result.isError(), qPrintable(fn + QStringLiteral(": ") + result.toString()));
            // Both sides as compact JSON with sorted keys, through QJsonDocument.
            const QJsonValue actual = QJsonValue::fromVariant(
                QJsonDocument::fromJson(json.property(QStringLiteral("stringify")).call({result}).toString()
                    .prepend(QLatin1Char('[')).append(QLatin1Char(']')).toUtf8()).array().first().toVariant());
            const QJsonValue expected = c.value(QStringLiteral("out"));
            QVERIFY2(actual == expected,
                     qPrintable(QStringLiteral("%1%2: expected %3, got %4").arg(fn,
                         QString::fromUtf8(QJsonDocument(c.value(QStringLiteral("args")).toArray()).toJson(QJsonDocument::Compact)),
                         QString::fromUtf8(QJsonDocument(QJsonArray{expected}).toJson(QJsonDocument::Compact)),
                         QString::fromUtf8(QJsonDocument(QJsonArray{actual}).toJson(QJsonDocument::Compact)))));
        }
    }

    void initTestCase() {
        // Settings and recovery drafts go to a throwaway home, never the user's.
        QVERIFY(m_home.isValid());
        qputenv("XDG_CONFIG_HOME", QFile::encodeName(m_home.filePath(QStringLiteral("config"))));
        qputenv("XDG_DATA_HOME", QFile::encodeName(m_home.filePath(QStringLiteral("data"))));
        QStandardPaths::setTestModeEnabled(true);
        QCoreApplication::setOrganizationName(QStringLiteral("alibi-tests"));
        QQuickStyle::setStyle(QStringLiteral("Material"));
    }

    // Each test starts clean. Test mode keeps app data (recovery drafts) in
    // ~/.qttest whatever XDG_DATA_HOME says, so a draft a failed run left
    // there would otherwise be recovered into the next run's windows.
    void init() {
        QSettings().clear();
        QDir(QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation)).removeRecursively();
    }

    void syncthingNamesItsConflictCopies() {
        SyncthingProvider sync;
        QCOMPARE(sync.conflictOriginal(QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md")),
                 QStringLiteral("note.md"));
        QCOMPARE(sync.conflictOriginal(QStringLiteral("a.b.sync-conflict-20261210-201738-ABCD234.txt")),
                 QStringLiteral("a.b.txt"));
        QCOMPARE(sync.conflictOriginal(QStringLiteral("README.sync-conflict-20261210-201738-ABCD234")),
                 QStringLiteral("README"));
        QVERIFY(sync.conflictOriginal(QStringLiteral("note.md")).isEmpty());
        QVERIFY(sync.conflictOriginal(QStringLiteral("note.sync-conflict-2026-ABCD234.md")).isEmpty());
        QVERIFY(NoSyncProvider().conflictOriginal(QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md"))
                    .isEmpty());
    }

    void readsSyncthingsConfig() {
        QTemporaryDir dir;
        const QString config = syncthingConfig(dir.path(), 8384, QStringLiteral("~/Notes"));
        const auto found = SyncthingProvider::readConfig(config, QDir::homePath() + QStringLiteral("/Notes/"));
        QCOMPARE(found.address, QStringLiteral("http://127.0.0.1:8384"));
        QCOMPARE(found.apiKey, QStringLiteral("key"));
        QCOMPARE(found.folderId, QStringLiteral("notes"));
        QCOMPARE(found.folderDevices, (QStringList{QStringLiteral("ME"), QStringLiteral("PHONE")}));
        QCOMPARE(found.deviceNames.value(QStringLiteral("PHONE")), QStringLiteral("Phone"));
        QVERIFY(SyncthingProvider::readConfig(config, QStringLiteral("/somewhere/else")).folderId.isEmpty());
        QVERIFY(SyncthingProvider::readConfig(dir.filePath(QStringLiteral("none.xml")), QStringLiteral("/")).apiKey.isEmpty());
    }

    void followsSyncthingsState() {
        QTemporaryDir dir;
        FakeSyncthing syncthing;
        QVERIFY(syncthing.server.isListening());
        SyncthingProvider sync(nullptr, syncthingConfig(dir.path(), syncthing.server.serverPort(), dir.path()));
        sync.setFolder(dir.path());

        // The phone isn't connected yet.
        QTRY_COMPARE(sync.state(), QStringLiteral("offline"));
        QCOMPARE(sync.devices(), QStringList{QStringLiteral("Phone")});
        QVERIFY(sync.devicesOnline().isEmpty());

        // It connects, but hasn't got everything yet; then it has.
        syncthing.connections = QJsonObject{{QStringLiteral("connections"),
            QJsonObject{{QStringLiteral("PHONE"), QJsonObject{{QStringLiteral("connected"), true}}}}}};
        syncthing.completion = 60;
        syncthing.happen();
        QTRY_COMPARE(sync.state(), QStringLiteral("syncing"));
        QCOMPARE(sync.devicesOnline(), QStringList{QStringLiteral("Phone")});
        syncthing.completion = 100;
        syncthing.happen();
        QTRY_COMPARE(sync.state(), QStringLiteral("idle"));
        QVERIFY(sync.lastSynced().isValid());

        syncthing.folder = QJsonObject{{QStringLiteral("state"), QStringLiteral("error")},
                                       {QStringLiteral("error"), QStringLiteral("folder marker missing")}};
        syncthing.happen();
        QTRY_COMPARE(sync.state(), QStringLiteral("error"));
        QCOMPARE(sync.problem(), QStringLiteral("folder marker missing"));

        // Syncthing goes away.
        syncthing.server.close();
        for (QTcpSocket *socket : std::as_const(syncthing.waiting))
            socket->abort();
        QTRY_COMPARE(sync.state(), QStringLiteral("unavailable"));

        // A folder Syncthing doesn't share means no sync to speak of.
        sync.setFolder(QStringLiteral("/not/shared"));
        QCOMPARE(sync.state(), QStringLiteral("off"));
    }

    void listsFoldersThenNotes() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("b.txt")), "b"));
        QVERIFY(write(dir.filePath(QStringLiteral("a.md")), "a"));
        QVERIFY(write(dir.filePath(QStringLiteral("Note 10.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("Note 9.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("picture.png")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral(".hidden.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral(".alibi/backups/x.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("Projects/plan.md")), ""));

        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QCOMPARE(vault.problem(), QString());
        // Numbers sort as numbers, and case doesn't split the list.
        QCOMPARE(rows(vault), (QStringList{QStringLiteral("Projects@0"), QStringLiteral("a.md@0"),
                                           QStringLiteral("b.txt@0"), QStringLiteral("Note 9.md@0"),
                                           QStringLiteral("Note 10.md@0")}));

        vault.setExpanded(dir.filePath(QStringLiteral("Projects")), true);
        QCOMPARE(rows(vault).mid(0, 2), (QStringList{QStringLiteral("Projects@0"), QStringLiteral("plan.md@1")}));
        QVERIFY(vault.entryAt(0).value(QStringLiteral("expanded")).toBool());

        // Showing a note opens the folders above it.
        vault.setExpanded(dir.filePath(QStringLiteral("Projects")), false);
        vault.reveal(dir.filePath(QStringLiteral("Projects/plan.md")));
        QCOMPARE(vault.rowOf(dir.filePath(QStringLiteral("Projects/plan.md"))), 1);

        // Which folders are open is remembered for the next start.
        Vault again(&sync);
        again.setPath(dir.path());
        QCOMPARE(rows(again), rows(vault));
    }

    void conflictCopiesFollowTheirNote() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("note.md")), "winner"));
        QVERIFY(write(dir.filePath(QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md")), "other"));
        // A copy whose note is gone is just a note.
        QVERIFY(write(dir.filePath(QStringLiteral("gone.sync-conflict-20261210-201738-ABCD234.md")), "orphan"));

        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QCOMPARE(rows(vault), (QStringList{QStringLiteral("gone.sync-conflict-20261210-201738-ABCD234.md@0"),
                                           QStringLiteral("note.md@0"),
                                           QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md@1")}));
        QCOMPARE(vault.entries().at(1).conflicts, 1);
        QCOMPARE(vault.entries().at(2).conflictOf, QStringLiteral("note.md"));
        QVERIFY(vault.entries().at(0).conflictOf.isEmpty());

        // Without Syncthing nothing is a copy of anything.
        NoSyncProvider none;
        Vault plain(&none);
        plain.setPath(dir.path());
        QCOMPARE(plain.entries().at(1).conflicts, 0);
        QCOMPARE(plain.entries().at(2).depth, 0);
    }

    void createsNotesAndFoldersUnderUnusedNames() {
        QTemporaryDir dir;
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());

        const QString first = vault.createNote(dir.path());
        const QString second = vault.createNote(dir.path());
        QCOMPARE(QFileInfo(first).fileName(), QStringLiteral("Untitled.md"));
        QCOMPARE(QFileInfo(second).fileName(), QStringLiteral("Untitled 2.md"));

        const QString folder = vault.createFolder(dir.path());
        QCOMPARE(QFileInfo(folder).fileName(), QStringLiteral("New folder"));
        // A note made "in" a note goes beside it, and opens the folder it's in.
        QVERIFY(write(QDir(folder).filePath(QStringLiteral("inside.md")), ""));
        const QString inside = vault.createNote(vault.folderFor(QDir(folder).filePath(QStringLiteral("inside.md"))));
        QCOMPARE(QFileInfo(inside).absolutePath(), folder);
        QVERIFY(vault.rowOf(inside) > 0);
        // Outside the vault means the vault's top.
        QCOMPARE(QFileInfo(vault.createNote(QStringLiteral("/tmp"))).absolutePath(), dir.path());
    }

    void renamesKeepTheKindOfNote() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("draft.txt")), "text"));
        QVERIFY(write(dir.filePath(QStringLiteral("taken.md")), ""));
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QSignalSpy failures(&vault, &Vault::failed);

        const QString renamed = vault.rename(dir.filePath(QStringLiteral("draft.txt")), QStringLiteral(" Chapter one "));
        QCOMPARE(renamed, dir.filePath(QStringLiteral("Chapter one.txt")));
        QCOMPARE(read(renamed), QByteArray("text"));
        QCOMPARE(vault.rename(renamed, QStringLiteral("Chapter one.md")), dir.filePath(QStringLiteral("Chapter one.md")));

        // Nothing is overwritten, and nothing leaves its folder or hides.
        QVERIFY(vault.rename(dir.filePath(QStringLiteral("Chapter one.md")), QStringLiteral("taken")).isEmpty());
        QVERIFY(vault.rename(dir.filePath(QStringLiteral("Chapter one.md")), QStringLiteral("../out")).isEmpty());
        QVERIFY(vault.rename(dir.filePath(QStringLiteral("Chapter one.md")), QStringLiteral(".secret")).isEmpty());
        QVERIFY(vault.rename(dir.filePath(QStringLiteral("Chapter one.md")), QStringLiteral("  ")).isEmpty());
        QCOMPARE(failures.size(), 4);
        QVERIFY(QFileInfo::exists(dir.filePath(QStringLiteral("Chapter one.md"))));
        QCOMPARE(read(dir.filePath(QStringLiteral("taken.md"))), QByteArray());
    }

    void movesBetweenFolders() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("plan.md")), "the plan"));
        QVERIFY(write(dir.filePath(QStringLiteral("Book/one.md")), "one"));
        QVERIFY(write(dir.filePath(QStringLiteral("Book/Part/two.md")), "two"));
        QVERIFY(write(dir.filePath(QStringLiteral("Archive/plan.md")), "an old plan"));
        QVERIFY(QDir(dir.path()).mkpath(QStringLiteral("Empty")));
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QSignalSpy failures(&vault, &Vault::failed);

        // Into a folder, and back out to the top.
        const QString moved = vault.move(dir.filePath(QStringLiteral("Book/one.md")), dir.filePath(QStringLiteral("Empty")));
        QCOMPARE(moved, dir.filePath(QStringLiteral("Empty/one.md")));
        QCOMPARE(read(moved), QByteArray("one"));
        QVERIFY(vault.contains(moved) && vault.rowOf(moved) >= 0);
        QCOMPARE(vault.move(moved, QString()), dir.filePath(QStringLiteral("one.md")));

        // A folder takes what is inside it along, and stays open.
        vault.setExpanded(dir.filePath(QStringLiteral("Book")), true);
        const QString book = vault.move(dir.filePath(QStringLiteral("Book")), dir.filePath(QStringLiteral("Empty")));
        QCOMPARE(book, dir.filePath(QStringLiteral("Empty/Book")));
        QCOMPARE(read(dir.filePath(QStringLiteral("Empty/Book/Part/two.md"))), QByteArray("two"));
        QVERIFY(vault.entryAt(vault.rowOf(book)).value(QStringLiteral("expanded")).toBool());

        // Where it already is, it stays, without a complaint.
        QCOMPARE(vault.move(book, dir.filePath(QStringLiteral("Empty"))), book);
        QCOMPARE(failures.size(), 0);

        // Never into itself, never over another file, never out of the vault.
        QVERIFY(vault.move(book, dir.filePath(QStringLiteral("Empty/Book/Part"))).isEmpty());
        QVERIFY(vault.move(dir.filePath(QStringLiteral("plan.md")), dir.filePath(QStringLiteral("Archive"))).isEmpty());
        QVERIFY(vault.move(dir.filePath(QStringLiteral("plan.md")), QDir::tempPath()).isEmpty());
        QCOMPARE(failures.size(), 3);
        QCOMPARE(read(dir.filePath(QStringLiteral("plan.md"))), QByteArray("the plan"));
        QCOMPARE(read(dir.filePath(QStringLiteral("Archive/plan.md"))), QByteArray("an old plan"));
    }

    void conflictCopiesMoveWithTheirNote() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("note.md")), "mine"));
        QVERIFY(write(dir.filePath(QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md")), "theirs"));
        QVERIFY(QDir(dir.path()).mkpath(QStringLiteral("Folder")));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());

        QCOMPARE(vault.move(dir.filePath(QStringLiteral("note.md")), dir.filePath(QStringLiteral("Folder"))),
                 dir.filePath(QStringLiteral("Folder/note.md")));
        QCOMPARE(read(dir.filePath(QStringLiteral("Folder/note.sync-conflict-20261210-201738-ABCD234.md"))),
                 QByteArray("theirs"));
        QVERIFY(!QFileInfo::exists(dir.filePath(QStringLiteral("note.sync-conflict-20261210-201738-ABCD234.md"))));
    }

    void trashKeepsWhatItRemoves() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("Projects/plan.md")), "the plan"));
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());

        QVERIFY(vault.moveToTrash(dir.filePath(QStringLiteral("Projects/plan.md"))));
        QVERIFY(!QFileInfo::exists(dir.filePath(QStringLiteral("Projects/plan.md"))));
        const QStringList removals = QDir(dir.filePath(QStringLiteral(".alibi/trash"))).entryList(QDir::Dirs | QDir::NoDotAndDotDot);
        QCOMPARE(removals.size(), 1);
        QCOMPARE(read(dir.filePath(QStringLiteral(".alibi/trash/%1/Projects/plan.md").arg(removals.first()))),
                 QByteArray("the plan"));

        // The vault itself, and anything outside it, stay put.
        QVERIFY(!vault.moveToTrash(dir.path()));
        QVERIFY(!vault.moveToTrash(QStringLiteral("/tmp")));
    }

    void backupsKeepTextAboutToBeLost() {
        QTemporaryDir dir;
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());

        vault.backup(dir.filePath(QStringLiteral("Projects/plan.md")), QStringLiteral("unsaved words"),
                     QStringLiteral("unsaved"));
        const QStringList backups = QDir(dir.filePath(QStringLiteral(".alibi/backups/Projects"))).entryList(QDir::Files);
        QCOMPARE(backups.size(), 1);
        QVERIFY(backups.first().startsWith(QStringLiteral("plan ")));
        QVERIFY(backups.first().endsWith(QStringLiteral(" unsaved.md")));
        QCOMPARE(read(dir.filePath(QStringLiteral(".alibi/backups/Projects/") + backups.first())),
                 QByteArray("unsaved words"));
        // Backups never show up among the notes.
        QCOMPARE(vault.rowCount(), 0);
    }

    void followsTheDisk() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("Projects/plan.md")), ""));
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        vault.setExpanded(dir.filePath(QStringLiteral("Projects")), true);

        // As a sync tool would: a new note, one in a folder, and a removal.
        QVERIFY(write(dir.filePath(QStringLiteral("arrived.md")), "hello"));
        QVERIFY(write(dir.filePath(QStringLiteral("Projects/notes.md")), ""));
        QTRY_VERIFY(vault.rowOf(dir.filePath(QStringLiteral("arrived.md"))) >= 0);
        QTRY_VERIFY(vault.rowOf(dir.filePath(QStringLiteral("Projects/notes.md"))) >= 0);
        QVERIFY(QFile::remove(dir.filePath(QStringLiteral("arrived.md"))));
        QTRY_COMPARE(vault.rowOf(dir.filePath(QStringLiteral("arrived.md"))), -1);
    }

    void saysWhatIsWrongWithTheFolder() {
        QTemporaryDir dir;
        NoSyncProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.filePath(QStringLiteral("not/yet")));
        QCOMPARE(vault.problem(), QStringLiteral("missing"));

        // Made elsewhere, it is picked up on its own.
        QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("not"))));
        QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("not/yet"))));
        QTRY_COMPARE(vault.problem(), QString());

        QVERIFY(write(dir.filePath(QStringLiteral("file")), ""));
        vault.setPath(dir.filePath(QStringLiteral("file")));
        QCOMPARE(vault.problem(), QStringLiteral("notFolder"));

        vault.setPath(dir.filePath(QStringLiteral("made")));
        vault.createFolderIfMissing();
        QCOMPARE(vault.problem(), QString());
        QVERIFY(QFileInfo(dir.filePath(QStringLiteral("made"))).isDir());
    }

    void windowOpensNotesFromTheVault() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("first.md")), "# First\n"));
        QVERIFY(write(dir.filePath(QStringLiteral("second.md")), "# Second\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        Backend backend;
        connect(&backend, &Backend::aboutToDiscard, &vault, &Vault::backup);

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        // Folio's Theme, on its fallback palette: no Omarchy theme, no Hyprland.
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                    QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> window(component.create());
        QVERIFY2(window, qPrintable(component.errorString()));

        QObject *sidebar = window->findChild<QObject *>(QStringLiteral("vaultSidebar"));
        QVERIFY(sidebar);
        QObject *tree = window->findChild<QObject *>(QStringLiteral("vaultTree"));
        QVERIFY(tree);
        QTRY_COMPARE(tree->property("count").toInt(), 2);

        // Opening from the list puts the note in the editor and marks it.
        QMetaObject::invokeMethod(sidebar, "activate", Q_ARG(QVariant, 1), Q_ARG(QVariant, false));
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(dir.filePath(QStringLiteral("second.md"))));
        QObject *editor = window->findChild<QObject *>(QStringLiteral("sourceEditor"));
        QCOMPARE(editor->property("text").toString(), QStringLiteral("# Second\n"));
        QCOMPARE(sidebar->property("currentPath").toString(), dir.filePath(QStringLiteral("second.md")));

        // A change from another device, with nothing unsaved here, simply
        // arrives; with unsaved words, they're kept before anything is replaced.
        QVERIFY(write(dir.filePath(QStringLiteral("second.md")), "# Second\n\nFrom the phone.\n"));
        QTRY_COMPARE(editor->property("text").toString(), QStringLiteral("# Second\n\nFrom the phone.\n"));
        QVERIFY(!backend.modified());

        editor->setProperty("text", QStringLiteral("# Second\n\nMine, unsaved.\n"));
        backend.holdAutoSave(true);
        backend.reloadFromDisk();
        const QStringList backups = QDir(dir.filePath(QStringLiteral(".alibi/backups"))).entryList(QDir::Files);
        QCOMPARE(backups.size(), 1);
        QCOMPARE(read(dir.filePath(QStringLiteral(".alibi/backups/") + backups.first())),
                 QByteArray("# Second\n\nMine, unsaved.\n"));

        // Ctrl+N's work: a new note in the vault, opened at once, and only
        // written, and listed, once something is in it.
        QMetaObject::invokeMethod(window.data(), "newNote");
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(dir.filePath(QStringLiteral("Untitled.md"))));
        QVERIFY(backend.draft());
        QCOMPARE(tree->property("count").toInt(), 2);
        backend.holdAutoSave(false);
        editor->setProperty("text", QStringLiteral("new"));
        QTRY_COMPARE(tree->property("count").toInt(), 3);

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void outlineListsTheHeadings() {
        const QString text = QStringLiteral("# Title\n"
                                            "Text with # no heading\n"
                                            "## **Bold** part ##\n"
                                            "```\n"
                                            "# not a heading, code\n"
                                            "````\n"
                                            "#hashtag\n"
                                            "   ### Indented `code` title\n"
                                            "    # four spaces is code\n"
                                            "#\n"
                                            "###### Six\n");
        const QVariantList headings = Outline::headings(text);
        QStringList seen;
        for (const QVariant &heading : headings) {
            const QVariantMap map = heading.toMap();
            seen << QStringLiteral("%1:%2").arg(map.value(QStringLiteral("level")).toInt()).arg(map.value(QStringLiteral("title")).toString());
        }
        QCOMPARE(seen, (QStringList{QStringLiteral("1:Title"), QStringLiteral("2:Bold part"),
                                    QStringLiteral("3:Indented code title"), QStringLiteral("6:Six")}));
        // Positions are the editor's, so a click lands on the heading.
        const QVariantMap second = headings.at(1).toMap();
        QCOMPARE(second.value(QStringLiteral("position")).toInt(), int(text.indexOf(QStringLiteral("## **Bold"))));
        QCOMPARE(second.value(QStringLiteral("textStart")).toInt(), int(text.indexOf(QStringLiteral("**Bold"))));

        // An unclosed fence keeps everything after it as code.
        QCOMPARE(Outline::headings(QStringLiteral("~~~\n# a\n```\n# b\n")).size(), 0);
    }

    void tabsKeepTheirOrderAndTheFront() {
        QTemporaryDir dir;
        const QString a = dir.filePath(QStringLiteral("a.md")), b = dir.filePath(QStringLiteral("b.md")),
                      c = dir.filePath(QStringLiteral("Folder/c.txt"));
        QVERIFY(write(a, "") && write(b, "") && write(c, ""));

        TabList tabs;
        QCOMPARE(tabs.current(), -1);
        tabs.setCurrent(tabs.add(a));
        tabs.setCurrent(tabs.add(c, tabs.current()));
        // A new tab goes right after the one in front; an open note keeps its tab.
        QCOMPARE(tabs.add(b, 0), 1);
        QCOMPARE(tabs.paths(), (QStringList{a, b, c}));
        QCOMPARE(tabs.current(), 2);
        QCOMPARE(tabs.add(a), 0);
        QCOMPARE(tabs.data(tabs.index(0), TabList::TitleRole).toString(), QStringLiteral("a"));
        QCOMPARE(tabs.data(tabs.index(2), TabList::TitleRole).toString(), QStringLiteral("c.txt"));

        tabs.remember(2, 7, 120);
        QCOMPARE(tabs.cursorAt(2), 7);
        QCOMPARE(tabs.scrollAt(2), 120.0);

        // Closing the front tab hands over to the neighbour, the right one first.
        tabs.setCurrent(1);
        QSignalSpy front(&tabs, &TabList::currentChanged);
        tabs.remove(1);
        QCOMPARE(front.size(), 1);
        QCOMPARE(tabs.currentPath(), c);
        tabs.remove(1);
        QCOMPARE(tabs.currentPath(), a);
        QVERIFY(tabs.canReopen());
        QCOMPARE(tabs.takeClosed(), c);
        QCOMPARE(tabs.takeClosed(), b);

        // Renames carry tabs along, folders included; removals close them.
        tabs.add(b);
        tabs.add(c);
        tabs.renamed(dir.filePath(QStringLiteral("Folder")), dir.filePath(QStringLiteral("Moved")));
        QCOMPARE(tabs.pathAt(2), dir.filePath(QStringLiteral("Moved/c.txt")));
        tabs.replace(0, b);
        QCOMPARE(tabs.paths(), (QStringList{b, dir.filePath(QStringLiteral("Moved/c.txt"))}));
        tabs.removedPath(dir.filePath(QStringLiteral("Moved")));
        QCOMPARE(tabs.paths(), QStringList{b});

        // They come back next time, without notes that are gone meanwhile.
        tabs.setCurrent(tabs.add(a));
        TabList again;
        again.load();
        QCOMPARE(again.paths(), (QStringList{b, a}));
        QCOMPARE(again.current(), 1);
        QVERIFY(QFile::remove(b));
        TabList later;
        later.load();
        QCOMPARE(later.paths(), QStringList{a});
        QCOMPARE(later.current(), 0);
    }

    void tabsMoveAlongTheRow() {
        QTemporaryDir dir;
        QStringList paths;
        for (const char *name : {"a.md", "b.md", "c.md", "d.md"}) {
            paths << dir.filePath(QString::fromLatin1(name));
            QVERIFY(write(paths.last(), ""));
        }
        TabList tabs;
        for (const QString &path : paths)
            tabs.add(path);
        tabs.setCurrent(1);
        tabs.remember(1, 5, 40);

        // The tab in front goes along, caret and all.
        QSignalSpy moves(&tabs, &QAbstractItemModel::rowsMoved);
        tabs.move(1, 3);
        QCOMPARE(moves.size(), 1);
        QCOMPARE(tabs.paths(), (QStringList{paths[0], paths[2], paths[3], paths[1]}));
        QCOMPARE(tabs.current(), 3);
        QCOMPARE(tabs.cursorAt(3), 5);
        // Another tab passing it leaves it in front, one place over.
        tabs.move(0, 3);
        QCOMPARE(tabs.paths(), (QStringList{paths[2], paths[3], paths[1], paths[0]}));
        QCOMPARE(tabs.currentPath(), paths[1]);
        tabs.move(3, 0);
        QCOMPARE(tabs.currentPath(), paths[1]);
        QCOMPARE(tabs.current(), 3);
        // Out of range, or nowhere: nothing happens.
        tabs.move(0, 4);
        tabs.move(-1, 0);
        tabs.move(2, 2);
        QCOMPARE(moves.size(), 3);

        // The new order is the one that comes back.
        TabList again;
        again.load();
        QCOMPARE(again.paths(), tabs.paths());
        QCOMPARE(again.current(), 3);
    }

    void windowDragsTabsAlongTheRow() {
        QTemporaryDir dir;
        const QString a = dir.filePath(QStringLiteral("a.md")), b = dir.filePath(QStringLiteral("b.md")),
                      c = dir.filePath(QStringLiteral("a much longer name.md"));
        QVERIFY(write(a, "first\n") && write(b, "second\n") && write(c, "third\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));

        for (const QString &path : {a, b, c})
            QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, path), Q_ARG(QVariant, true));
        QCOMPARE(tabs.paths(), (QStringList{a, b, c}));
        QMetaObject::invokeMethod(window, "showTab", Q_ARG(QVariant, 0));
        QCOMPARE(tabs.current(), 0);

        auto *strip = window->findChild<QQuickItem *>(QStringLiteral("tabStrip"));
        QVERIFY(strip);
        const auto tabAt = [&](int index) {
            QQuickItem *item = nullptr;
            QMetaObject::invokeMethod(strip, "itemAtIndex", Q_RETURN_ARG(QQuickItem *, item), Q_ARG(int, index));
            return item;
        };
        const auto spot = [&](int index, qreal along) {
            QQuickItem *item = tabAt(index);
            return item ? item->mapToScene(QPointF(item->width() * along, item->height() / 2)).toPoint() : QPoint();
        };
        const auto drag = [&](QPoint from, QPoint to) {
            QTest::mousePress(window, Qt::LeftButton, {}, from);
            for (int step = 1; step <= 10; ++step) {
                QTest::mouseMove(window, from + (to - from) * step / 10);
                QTest::qWait(10);
            }
            QTest::mouseRelease(window, Qt::LeftButton, {}, to);
            QTest::qWait(200);
        };

        // The front tab, held near its left edge, dragged past the middle of
        // the long one: it ends up last, still in front, the note unchanged.
        QQuickItem *front = tabAt(0);
        drag(spot(0, 0.2), spot(2, 0.75) + QPoint(int(front->width() * 0.2), 0));
        QCOMPARE(tabs.paths(), (QStringList{b, c, a}));
        QCOMPARE(tabs.current(), 2);
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(a));
        // It settles back into its place.
        QTRY_COMPARE(front->childItems().constLast()->x(), 0.0);

        // A short drag, not as far as a neighbour's middle, moves nothing and
        // doesn't switch tabs either.
        drag(spot(0, 0.5), spot(0, 0.5) + QPoint(30, 0));
        QCOMPARE(tabs.paths(), (QStringList{b, c, a}));
        QCOMPARE(tabs.current(), 2);

        // A plain click still picks the tab.
        QTest::mouseClick(window, Qt::LeftButton, {}, spot(0, 0.5));
        QTRY_COMPARE(tabs.current(), 0);
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(b));

        // From the keyboard, with the caret in the text.
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        QVERIFY(editor);
        editor->forceActiveFocus();
        QTest::keyClick(window, Qt::Key_PageDown, Qt::ControlModifier | Qt::ShiftModifier);
        QCOMPARE(tabs.paths(), (QStringList{c, b, a}));
        QCOMPARE(tabs.current(), 1);
        QTest::keyClick(window, Qt::Key_PageUp, Qt::ControlModifier | Qt::ShiftModifier);
        QTest::keyClick(window, Qt::Key_PageUp, Qt::ControlModifier | Qt::ShiftModifier);
        QCOMPARE(tabs.paths(), (QStringList{b, c, a}));
        QCOMPARE(tabs.current(), 0);

        // While the tabs fit, no carets; with more than fit, a caret either
        // side, the one towards the end dimmed while the row is at its end.
        auto *back = window->findChild<QQuickItem *>(QStringLiteral("tabsBack"));
        auto *on = window->findChild<QQuickItem *>(QStringLiteral("tabsOn"));
        QVERIFY(back && on);
        QVERIFY(!back->isVisible() && !on->isVisible());
        for (int i = 0; i < 12; ++i) {
            const QString more = dir.filePath(QStringLiteral("note %1.md").arg(i));
            QVERIFY(write(more, "more\n"));
            QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, more), Q_ARG(QVariant, true));
        }
        QTRY_VERIFY(back->isVisible() && on->isVisible());
        // The new tab in front is in view.
        QQuickItem *newest = tabAt(tabs.current());
        QVERIFY(newest);
        QVERIFY(newest->x() >= strip->property("contentX").toReal() - 0.5);
        QVERIFY(newest->x() + newest->width() <= strip->property("contentX").toReal() + strip->width() + 0.5);
        // The carets sit clear of the tabs and of the panel buttons.
        QVERIFY(back->mapToScene(QPointF(back->width(), 0)).x() < strip->mapToScene(QPointF(0, 0)).x());
        QVERIFY(on->mapToScene(QPointF(0, 0)).x() > strip->mapToScene(QPointF(strip->width(), 0)).x());
        auto *outlineToggle = window->findChild<QQuickItem *>(QStringLiteral("outlineToggle"));
        QVERIFY(on->mapToScene(QPointF(on->width(), 0)).x() < outlineToggle->mapToScene(QPointF(0, 0)).x());

        // The carets walk the row to either end, where they dim.
        const auto clickOn = [&](QQuickItem *caret) {
            QTest::mouseClick(window, Qt::LeftButton, {}, caret->mapToScene(QPointF(caret->width() / 2, caret->height() / 2)).toPoint());
            QTest::qWait(250);
        };
        for (int i = 0; i < 20 && !strip->property("atXEnd").toBool(); ++i)
            clickOn(on);
        QVERIFY(strip->property("atXEnd").toBool());
        QVERIFY(!on->isEnabled());
        QVERIFY(back->isEnabled());
        qreal before = strip->property("contentX").toReal();
        clickOn(back);
        QVERIFY(strip->property("contentX").toReal() < before);
        QVERIFY(on->isEnabled());
        for (int i = 0; i < 20 && !strip->property("atXBeginning").toBool(); ++i)
            clickOn(back);
        QVERIFY(strip->property("atXBeginning").toBool());
        QVERIFY(!back->isEnabled());
        QCOMPARE(tabAt(0)->mapToScene(QPointF(0, 0)).x(), strip->mapToScene(QPointF(0, 0)).x());
        clickOn(on);
        QVERIFY(strip->property("contentX").toReal() > 0);
        // A tab cut off at the right edge before the click is wholly in view after it.
        const qreal right = strip->property("contentX").toReal() + strip->width();
        int whole = 0;
        while (tabAt(whole + 1) && tabAt(whole + 1)->x() + tabAt(whole + 1)->width() <= right + 0.5)
            ++whole;
        QVERIFY(qAbs(tabAt(whole)->x() + tabAt(whole)->width() - right) < 1);

        // The wheel runs along the row as well.
        before = strip->property("contentX").toReal();
        const QPointF over = strip->mapToScene(QPointF(strip->width() / 2, strip->height() / 2));
        QWheelEvent wheel(over, window->mapToGlobal(over), {}, QPoint(0, -120), Qt::NoButton, {},
                          Qt::NoScrollPhase, false);
        QGuiApplication::sendEvent(window, &wheel);
        QTRY_VERIFY(strip->property("contentX").toReal() > before);

        // A narrower window keeps the tab in front in view.
        const auto frontInView = [&]() {
            QQuickItem *item = tabAt(tabs.current());
            const qreal left = strip->property("contentX").toReal();
            return item && item->x() >= left - 0.5 && item->x() + item->width() <= left + strip->width() + 0.5;
        };
        QMetaObject::invokeMethod(window, "showTab", Q_ARG(QVariant, tabs.count() - 1));
        QTRY_VERIFY(frontInView());
        window->resize(900, 800);
        QTRY_VERIFY(frontInView());

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void windowScrollsThePage() {
        QTemporaryDir dir;
        const QString a = dir.filePath(QStringLiteral("a.md"));
        QByteArray text;
        for (int i = 0; i < 400; ++i)
            text += "line " + QByteArray::number(i) + "\n";
        QVERIFY(write(a, text));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, a), Q_ARG(QVariant, false));

        auto *flick = window->findChild<QQuickItem *>(QStringLiteral("editorScroll"));
        auto *bar = window->findChild<QQuickItem *>(QStringLiteral("editorScrollBar"));
        QVERIFY(flick && bar);
        const QRectF page = flick->mapRectToScene(QRectF(0, 0, flick->width(), flick->height()));
        const QRectF track = bar->mapRectToScene(QRectF(0, 0, bar->width(), bar->height()));

        // The bar runs the page's whole height, from under the tabs down.
        QCOMPARE(track.top(), qreal(window->property("tabBarHeight").toInt()));
        QCOMPARE(track.bottom(), qreal(window->height()));

        // It shows with the pointer anywhere on the page: over the text, in
        // the margin beside it, on the bar; not off the page.
        auto *thumb = bar->property("contentItem").value<QQuickItem *>();
        QVERIFY(thumb);
        const qreal middle = page.center().y();
        const QPointF margin(page.right() + 6, middle), onBar(track.center().x(), middle);
        const auto pointAt = [&](QPointF where) {
            QTest::mouseMove(window, where.toPoint());
            QTest::qWait(700);
        };
        pointAt(QPointF(100, 400));
        QTRY_VERIFY(!thumb->isVisible());
        for (const QPointF &where : {page.center(), margin, onBar}) {
            pointAt(where);
            QVERIFY2(thumb->isVisible(), qPrintable(QStringLiteral("at %1,%2").arg(where.x()).arg(where.y())));
        }
        pointAt(QPointF(100, 400));
        QTRY_VERIFY(!thumb->isVisible());

        const auto scrolled = [&](QPointF where, QPoint pixels, QPoint angle, Qt::ScrollPhase phase) {
            flick->setProperty("contentY", 0);
            QWheelEvent wheel(where, window->mapToGlobal(where), pixels, angle, Qt::NoButton, {}, phase, false);
            QGuiApplication::sendEvent(window, &wheel);
            QTest::qWait(400);
            return flick->property("contentY").toReal();
        };
        // A wheel notch as Hyprland sends it, a few pixels besides the angle
        // and no phase, goes three lines, wherever on the page it turns.
        const qreal notch = scrolled(page.center(), QPoint(0, -15), QPoint(0, -120), Qt::NoScrollPhase);
        QCOMPARE(notch, qreal(qRound(120 * window->property("textScale").toReal())));
        QCOMPARE(scrolled(margin, QPoint(0, -15), QPoint(0, -120), Qt::NoScrollPhase), notch);
        QCOMPARE(scrolled(onBar, QPoint(0, -15), QPoint(0, -120), Qt::NoScrollPhase), notch);
        // Fingers on a touchpad move the page by just their pixels.
        QCOMPARE(scrolled(page.center(), QPoint(0, -15), QPoint(0, -120), Qt::ScrollUpdate), 15.0);

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void windowSwitchesBetweenTabs() {
        QTemporaryDir dir;
        const QString a = dir.filePath(QStringLiteral("a.md")), b = dir.filePath(QStringLiteral("b.md"));
        QVERIFY(write(a, "# One\nalpha beta gamma\n\n## Two\nmore\n"));
        QVERIFY(write(b, "second note\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        // Folio's Theme, on its fallback palette: no Omarchy theme, no Hyprland.
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                    QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        Outline outline;
        engine.rootContext()->setContextProperty(QStringLiteral("outline"), &outline);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> window(component.create());
        QVERIFY2(window, qPrintable(component.errorString()));
        QObject *editor = window->findChild<QObject *>(QStringLiteral("sourceEditor"));
        QVERIFY(editor);
        QObject *empty = window->findChild<QObject *>(QStringLiteral("noNoteOpen"));
        QVERIFY(empty);
        QVERIFY(empty->property("visible").toBool());

        const auto open = [&](const QString &path, bool newTab) {
            QMetaObject::invokeMethod(window.data(), "openNote", Q_ARG(QVariant, path), Q_ARG(QVariant, newTab));
        };
        const auto call = [&](const char *function, const QVariant &argument) {
            QMetaObject::invokeMethod(window.data(), function, Q_ARG(QVariant, argument));
        };

        open(a, false);
        QCOMPARE(tabs.paths(), QStringList{a});
        // The outline follows the text, and a heading in it is a way there.
        QTRY_COMPARE(window->property("outlineHeadings").toList().size(), 2);
        QMetaObject::invokeMethod(window.data(), "goToHeading", Q_ARG(QVariant, 24), Q_ARG(QVariant, 27));
        QCOMPARE(editor->property("cursorPosition").toInt(), 27);
        QVERIFY(!empty->property("visible").toBool());
        editor->setProperty("cursorPosition", 6);
        open(b, true);
        QCOMPARE(tabs.paths(), (QStringList{a, b}));
        QCOMPARE(editor->property("text").toString(), QStringLiteral("second note\n"));

        // Words typed in one tab are saved on the way to another, and the
        // first tab comes back with its caret where it was.
        editor->setProperty("text", QStringLiteral("second note, edited\n"));
        QVERIFY(backend.modified());
        call("showTab", 0);
        QCOMPARE(read(b), QByteArray("second note, edited\n"));
        QCOMPARE(editor->property("text").toString(), QStringLiteral("# One\nalpha beta gamma\n\n## Two\nmore\n"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 6);

        // Picking a note that has a tab goes to that tab; another note
        // takes the place of the one in front.
        open(b, false);
        QCOMPARE(tabs.current(), 1);
        QVERIFY(write(dir.filePath(QStringLiteral("c.md")), "third\n"));
        open(dir.filePath(QStringLiteral("c.md")), false);
        QCOMPARE(tabs.paths(), (QStringList{a, dir.filePath(QStringLiteral("c.md"))}));

        // A rename keeps the tab and the place in it.
        editor->setProperty("cursorPosition", 3);
        const QString renamed = vault.rename(dir.filePath(QStringLiteral("c.md")), QStringLiteral("third"));
        QMetaObject::invokeMethod(window.data(), "noteRenamed", Q_ARG(QVariant, dir.filePath(QStringLiteral("c.md"))),
                                  Q_ARG(QVariant, renamed));
        QCOMPARE(tabs.pathAt(1), renamed);
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(renamed));
        QCOMPARE(editor->property("cursorPosition").toInt(), 3);

        // Trashing the note in front closes its tab and shows the next.
        QVERIFY(vault.moveToTrash(renamed));
        call("noteTrashed", renamed);
        QCOMPARE(tabs.paths(), QStringList{a});
        QCOMPARE(backend.fileUrl(), QUrl::fromLocalFile(a));

        // With the last tab closed, the page is empty and says what to do.
        call("closeTab", 0);
        QCOMPARE(tabs.count(), 0);
        QVERIFY(backend.fileUrl().isEmpty());
        QVERIFY(empty->property("visible").toBool());
        QMetaObject::invokeMethod(window.data(), "reopenClosedTab");
        QCOMPARE(tabs.paths(), QStringList{a});
        QCOMPARE(editor->property("text").toString(), QStringLiteral("# One\nalpha beta gamma\n\n## Two\nmore\n"));

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void windowDragsNotesBetweenFolders() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("Folder/inside.md")), "inside"));
        QVERIFY(write(dir.filePath(QStringLiteral("note.md")), "loose"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));

        auto *tree = window->findChild<QQuickItem *>(QStringLiteral("vaultTree"));
        QVERIFY(tree);
        const auto rowCenter = [&](const QString &path) {
            QQuickItem *item = nullptr;
            QMetaObject::invokeMethod(tree, "itemAtIndex", Q_RETURN_ARG(QQuickItem *, item),
                                      Q_ARG(int, vault.rowOf(path)));
            return item ? item->mapToScene(QPointF(item->width() / 2, item->height() / 2)).toPoint() : QPoint();
        };
        const auto drag = [&](QPoint from, QPoint to) {
            QTest::mousePress(window, Qt::LeftButton, {}, from);
            for (int step = 1; step <= 10; ++step) {
                QTest::mouseMove(window, from + (to - from) * step / 10);
                QTest::qWait(10);
            }
            QTest::mouseRelease(window, Qt::LeftButton, {}, to);
            QTest::qWait(50);
        };

        // Onto a folder: into it.
        const QString note = dir.filePath(QStringLiteral("note.md"));
        const QString moved = dir.filePath(QStringLiteral("Folder/note.md"));
        drag(rowCenter(note), rowCenter(dir.filePath(QStringLiteral("Folder"))));
        QTRY_VERIFY(QFileInfo::exists(moved));
        QVERIFY(!QFileInfo::exists(note));

        // Onto the empty space under the notes: back out to the top.
        const QPoint below = tree->mapToScene(QPointF(tree->width() / 2, tree->height() - 20)).toPoint();
        QTRY_VERIFY(vault.rowOf(moved) >= 0);
        drag(rowCenter(moved), below);
        QTRY_VERIFY(QFileInfo::exists(note));
        QCOMPARE(read(note), QByteArray("loose"));

        // Let go outside the tree: nothing moves.
        const QPoint page = QPoint(900, 400);
        drag(rowCenter(note), page);
        QVERIFY(QFileInfo::exists(note));

        // With more notes than fit, the tree's scroll bar shows as soon as the
        // pointer is over the tree, not only over the bar.
        for (int i = 0; i < 40; ++i)
            QVERIFY(write(dir.filePath(QStringLiteral("many/%1.md").arg(i)), "x"));
        vault.setExpanded(dir.filePath(QStringLiteral("many")), true);
        auto *bar = window->findChild<QQuickItem *>(QStringLiteral("treeScrollBar"));
        QVERIFY(bar);
        auto *thumb = bar->property("contentItem").value<QQuickItem *>();
        QVERIFY(thumb);
        QTRY_VERIFY(bar->property("size").toReal() < 1);
        QTest::mouseMove(window, QPoint(900, 400));
        QTRY_VERIFY(!thumb->isVisible());
        QTest::mouseMove(window, tree->mapToScene(QPointF(40, 40)).toPoint());
        QTRY_VERIFY(thumb->isVisible());
        QTest::mouseMove(window, QPoint(900, 400));
        QTRY_VERIFY(!thumb->isVisible());

        // The tree's edge drags wider, and a double click puts it back.
        auto *edge = window->findChild<QQuickItem *>(QStringLiteral("sidebarEdge"));
        QVERIFY(edge);
        const int before = window->property("sidebarWidth").toInt();
        const QPoint grip = edge->mapToScene(QPointF(edge->width() / 2, 300)).toPoint();
        drag(grip, grip + QPoint(80, 0));
        QCOMPARE(window->property("sidebarWidth").toInt(), before + 80);
        const QPoint moved2 = edge->mapToScene(QPointF(edge->width() / 2, 300)).toPoint();
        QTest::mouseDClick(window, Qt::LeftButton, {}, moved2);
        QTRY_COMPARE(window->property("sidebarWidth").toInt(), before);

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void windowWritesNewNotesOnlyOnceTheyChange() {
        QTemporaryDir dir;
        const QString kept = dir.filePath(QStringLiteral("kept.md"));
        QVERIFY(write(kept, "kept\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto *title = window->findChild<QQuickItem *>(QStringLiteral("noteTitle"));
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        QVERIFY(title && editor);
        const QString untitled = dir.filePath(QStringLiteral("Untitled.md"));
        const auto type = [&](const QString &text) {
            for (const QChar c : text)
                QTest::keyClick(window, c.toLatin1());
        };

        // A new note opens with its name ready to type over, and no file.
        QTest::keyClick(window, Qt::Key_N, Qt::ControlModifier);
        QTRY_COMPARE(tabs.currentPath(), untitled);
        QVERIFY(backend.draft());
        QVERIFY(!QFileInfo::exists(untitled));
        QVERIFY(title->hasActiveFocus());
        QCOMPARE(title->property("selectedText").toString(), QStringLiteral("Untitled"));

        // Naming it writes it, under that name, and Enter goes on to the text.
        type(QStringLiteral("Plan"));
        QTest::keyClick(window, Qt::Key_Return);
        const QString plan = dir.filePath(QStringLiteral("Plan.md"));
        QTRY_VERIFY(QFileInfo::exists(plan));
        QVERIFY(!QFileInfo::exists(untitled));
        QCOMPARE(tabs.currentPath(), plan);
        QVERIFY(!backend.draft());
        QVERIFY(editor->hasActiveFocus());

        // A written note's title renames its file.
        title->forceActiveFocus();
        QMetaObject::invokeMethod(title, "selectAll");
        type(QStringLiteral("Plans"));
        QTest::keyClick(window, Qt::Key_Return);
        const QString plans = dir.filePath(QStringLiteral("Plans.md"));
        QTRY_VERIFY(QFileInfo::exists(plans));
        QVERIFY(!QFileInfo::exists(plan));
        QCOMPARE(tabs.currentPath(), plans);

        // Another new note, left untouched: its tab goes, and it was never written.
        QTest::keyClick(window, Qt::Key_N, Qt::ControlModifier);
        QTRY_COMPARE(tabs.currentPath(), untitled);
        const int withDraft = tabs.count();
        // Pressed again while untouched, it stays the one draft.
        QTest::keyClick(window, Qt::Key_N, Qt::ControlModifier);
        QCOMPARE(tabs.count(), withDraft);
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, kept), Q_ARG(QVariant, true));
        QTRY_COMPARE(tabs.currentPath(), kept);
        QCOMPARE(tabs.indexOf(untitled), -1);
        QVERIFY(!QFileInfo::exists(untitled));

        // A draft written into by typing stays, under its default name.
        QTest::keyClick(window, Qt::Key_N, Qt::ControlModifier);
        QTRY_COMPARE(tabs.currentPath(), untitled);
        QTest::keyClick(window, Qt::Key_Return);
        type(QStringLiteral("words"));
        QTRY_COMPARE(read(untitled), QByteArray("words"));

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void renameTargetsAndImports() {
        QTemporaryDir dir;
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QVERIFY(write(dir.filePath(QStringLiteral("Ideas.md")), "ideas"));
        const QString note = dir.filePath(QStringLiteral("note.md"));
        QVERIFY(write(note, "x"));

        // Where a rename would go, as rename() works it out; "" for names
        // that can't be had. A draft, not on disk yet, works the same.
        QCOMPARE(vault.renameTarget(note, QStringLiteral("Plans")), dir.filePath(QStringLiteral("Plans.md")));
        QCOMPARE(vault.renameTarget(note, QStringLiteral(" Plans.txt ")), dir.filePath(QStringLiteral("Plans.txt")));
        QCOMPARE(vault.renameTarget(dir.filePath(QStringLiteral("draft.md")), QStringLiteral("Ideas")),
                 dir.filePath(QStringLiteral("Ideas.md")));
        for (const char *bad : {"", "  ", ".hidden", "a/b", ".."})
            QVERIFY2(vault.renameTarget(note, QString::fromLatin1(bad)).isEmpty(), bad);

        // A file from elsewhere comes in under its own name, or the next free one.
        QTemporaryDir elsewhere;
        const QString outside = elsewhere.filePath(QStringLiteral("Ideas.md"));
        QVERIFY(write(outside, "from outside"));
        QFile::setPermissions(outside, QFileDevice::ReadOwner);
        const QString copy = vault.importFile(outside, QString());
        QCOMPARE(copy, dir.filePath(QStringLiteral("Ideas 2.md")));
        QCOMPARE(read(copy), QByteArray("from outside"));
        QVERIFY(QFileInfo(copy).isWritable());
        QVERIFY(QFileInfo::exists(outside));
        QVERIFY(vault.rowOf(copy) >= 0);
        QSignalSpy failed(&vault, &Vault::failed);
        QVERIFY(vault.importFile(elsewhere.filePath(QStringLiteral("gone.md")), QString()).isEmpty());
        QCOMPARE(failed.size(), 1);
    }

    void windowTitleSaysWhyANameWontDo() {
        QTemporaryDir dir;
        const QString ideas = dir.filePath(QStringLiteral("Ideas.md"));
        QVERIFY(write(ideas, "the ideas\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto *title = window->findChild<QQuickItem *>(QStringLiteral("noteTitle"));
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        auto *notice = window->findChild<QQuickItem *>(QStringLiteral("titleNotice"));
        auto *noticeText = window->findChild<QQuickItem *>(QStringLiteral("titleNoticeText"));
        auto *action = window->findChild<QQuickItem *>(QStringLiteral("titleNoticeAction"));
        QVERIFY(title && editor && notice && noticeText && action);
        const auto type = [&](const QString &text) {
            for (const QChar c : text)
                QTest::keyClick(window, c.toLatin1());
        };
        const QString untitled = dir.filePath(QStringLiteral("Untitled.md"));

        // A new note named like one that exists: the note stays a draft
        // under its own name, the typed name stays (in red) with the reason
        // under it, and the caret stays in the title to put it right.
        QTest::keyClick(window, Qt::Key_N, Qt::ControlModifier);
        QTRY_COMPARE(tabs.currentPath(), untitled);
        QVERIFY(!notice->isVisible());
        type(QStringLiteral("Ideas"));
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(title->property("text").toString(), QStringLiteral("Ideas"));
        QVERIFY(title->hasActiveFocus());
        QVERIFY(backend.draft());
        QCOMPARE(tabs.currentPath(), untitled);
        QCOMPARE(read(ideas), QByteArray("the ideas\n"));
        QVERIFY(notice->isVisible());
        QCOMPARE(noticeText->property("text").toString(), QStringLiteral("Ideas already exists."));
        QVERIFY(action->isVisible());
        QCOMPARE(action->property("text").toString(), QStringLiteral("Open it"));
        QCOMPARE(title->property("color").value<QColor>(), folioTheme.red());

        // Another name puts it right, and the message goes.
        QTest::keyClick(window, Qt::Key_Backspace);
        QTest::keyClick(window, Qt::Key_Return);
        const QString idea = dir.filePath(QStringLiteral("Idea.md"));
        QTRY_VERIFY(QFileInfo::exists(idea));
        QCOMPARE(tabs.currentPath(), idea);
        QVERIFY(!notice->isVisible());
        QVERIFY(editor->hasActiveFocus());

        // A written note renamed to a taken name: nothing moves, and "Open
        // it" goes to the other note, the first keeping its name.
        title->forceActiveFocus();
        QMetaObject::invokeMethod(title, "selectAll");
        type(QStringLiteral("Ideas"));
        QTest::keyClick(window, Qt::Key_Tab);
        QVERIFY(title->hasActiveFocus());
        QVERIFY(QFileInfo::exists(idea));
        QVERIFY(notice->isVisible());
        // The line lays its parts out on the next frame.
        QTest::qWait(50);
        const QPoint link = action->mapToScene(QPointF(action->width() / 2, action->height() / 2)).toPoint();
        QTest::mouseClick(window, Qt::LeftButton, {}, link);
        QTRY_COMPARE(tabs.currentPath(), ideas);
        QVERIFY(!notice->isVisible());
        QCOMPARE(title->property("text").toString(), QStringLiteral("Ideas"));
        QVERIFY(QFileInfo::exists(idea));

        // Names that can't be used say why; Escape puts the name back.
        title->forceActiveFocus();
        QMetaObject::invokeMethod(title, "selectAll");
        type(QStringLiteral(".secret"));
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(noticeText->property("text").toString(),
                 QStringLiteral("A name can't start with a dot or contain a slash."));
        QVERIFY(!action->isVisible());
        QTest::keyClick(window, Qt::Key_Escape);
        QCOMPARE(title->property("text").toString(), QStringLiteral("Ideas"));
        QVERIFY(!notice->isVisible());
        QVERIFY(editor->hasActiveFocus());
        title->forceActiveFocus();
        QMetaObject::invokeMethod(title, "selectAll");
        QTest::keyClick(window, Qt::Key_Delete);
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(noticeText->property("text").toString(), QStringLiteral("A note needs a name."));
        // Clicking away keeps what was typed and why, until it is put right.
        editor->forceActiveFocus();
        QVERIFY(notice->isVisible());
        QVERIFY(QFileInfo::exists(ideas));

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void windowCopiesOutsideFilesIntoTheVault() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("in.md")), "inside\n"));
        QTemporaryDir elsewhere;
        const QString outside = elsewhere.filePath(QStringLiteral("letter.md"));
        QVERIFY(write(outside, "dear vault\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;

        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        auto *notice = window->findChild<QQuickItem *>(QStringLiteral("titleNotice"));
        auto *section = window->findChild<QQuickItem *>(QStringLiteral("outsideSection"));
        QVERIFY(editor && notice && section);
        // The sidebar's foot has a way to open a file.
        auto *openButton = window->findChild<QQuickItem *>(QStringLiteral("openFileButton"));
        QVERIFY(openButton && openButton->isVisible());
        const auto copyButtons = [&]() {
            // Rows made by a Repeater are only in the visual tree.
            QList<QQuickItem *> buttons;
            std::function<void(QQuickItem *)> walk = [&](QQuickItem *item) {
                if (item->objectName() == QStringLiteral("copyIntoVaultButton") && item->isVisible())
                    buttons << item;
                for (QQuickItem *child : item->childItems())
                    walk(child);
            };
            walk(window->contentItem());
            std::sort(buttons.begin(), buttons.end(), [](QQuickItem *a, QQuickItem *b) {
                return a->mapToScene(QPointF()).y() < b->mapToScene(QPointF()).y();
            });
            return buttons;
        };
        const auto click = [&](QQuickItem *item) {
            // Rows that just appeared are laid out on the next frame.
            QTest::qWait(50);
            QTest::mouseClick(window, Qt::LeftButton, {},
                              item->mapToScene(QPointF(item->width() / 2, item->height() / 2)).toPoint());
        };

        // Only notes from the vault open: no section above the tree.
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, dir.filePath(QStringLiteral("in.md"))),
                                  Q_ARG(QVariant, true));
        QTRY_VERIFY(!backend.fileUrl().isEmpty());
        QVERIFY(!section->isVisible());

        // Files from elsewhere are listed above it, each with a copy button;
        // the title line stays free for the note's name.
        const QString other = elsewhere.filePath(QStringLiteral("other.md"));
        QVERIFY(write(other, "other\n"));
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, other), Q_ARG(QVariant, true));
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, outside), Q_ARG(QVariant, true));
        QTRY_COMPARE(backend.fileUrl(), QUrl::fromLocalFile(outside));
        QTRY_VERIFY(section->isVisible());
        QTRY_COMPARE(copyButtons().size(), 2);
        QVERIFY(!notice->isVisible());

        // Words typed meanwhile go along; the copy takes the tab, the caret
        // where it was, and the original is left as it was saved.
        editor->setProperty("text", QStringLiteral("dear vault, more\n"));
        editor->setProperty("cursorPosition", 5);
        const int tab = tabs.current();
        // The rows are in tab order: other, then letter (in front).
        click(copyButtons().at(1));
        const QString copy = dir.filePath(QStringLiteral("letter.md"));
        QTRY_COMPARE(backend.fileUrl(), QUrl::fromLocalFile(copy));
        QCOMPARE(read(copy), QByteArray("dear vault, more\n"));
        QCOMPARE(tabs.current(), tab);
        QCOMPARE(tabs.currentPath(), copy);
        QCOMPARE(editor->property("cursorPosition").toInt(), 5);
        QVERIFY(vault.rowOf(copy) >= 0);
        QVERIFY(QFileInfo::exists(outside));
        QTRY_COMPARE(copyButtons().size(), 1);

        // A tab not in front is copied in too, and stays where it is.
        click(copyButtons().at(0));
        const QString otherCopy = dir.filePath(QStringLiteral("other.md"));
        QTRY_VERIFY(QFileInfo::exists(otherCopy));
        QCOMPARE(tabs.pathAt(1), otherCopy);
        QCOMPARE(tabs.currentPath(), copy);
        QTRY_VERIFY(!section->isVisible());

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    void resolvesAndCreatesLinkedNotes() {
        QTemporaryDir dir;
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        QVERIFY(QDir(dir.path()).mkpath(QStringLiteral("deep/er")));
        QVERIFY(QDir(dir.path()).mkpath(QStringLiteral(".hidden")));
        const QString top = dir.filePath(QStringLiteral("Plans.md"));
        const QString deep = dir.filePath(QStringLiteral("deep/Plans.md"));
        const QString deeper = dir.filePath(QStringLiteral("deep/er/Only.txt"));
        const QString home = dir.filePath(QStringLiteral("deep/Home.md"));
        QVERIFY(write(top, "top"));
        QVERIFY(write(deep, "deep"));
        QVERIFY(write(deeper, "only"));
        QVERIFY(write(home, "home"));
        QVERIFY(write(dir.filePath(QStringLiteral(".hidden/Secret.md")), "x"));

        // By name, case aside: the one beside the linking note first, then
        // the one nearest the top.
        QCOMPARE(vault.resolveLink(QStringLiteral("plans"), home), deep);
        QCOMPARE(vault.resolveLink(QStringLiteral("Plans"), dir.filePath(QStringLiteral("x.md"))), top);
        // A path picks one; an extension may be written; any kind of note.
        QCOMPARE(vault.resolveLink(QStringLiteral("deep/Plans"), top), deep);
        QCOMPARE(vault.resolveLink(QStringLiteral("Plans.md"), home), deep);
        QCOMPARE(vault.resolveLink(QStringLiteral("Only"), top), deeper);
        QCOMPARE(vault.resolveLink(QStringLiteral("er/Only"), top), deeper);
        // Hidden folders and missing notes have nothing.
        QCOMPARE(vault.resolveLink(QStringLiteral("Secret"), top), QString());
        QCOMPARE(vault.resolveLink(QStringLiteral("Nowhere"), top), QString());
        QCOMPARE(vault.resolveLink(QStringLiteral("lans"), top), QString());

        // A missing note is made at the top, or in the folders it names.
        const QString fresh = vault.createLinkedNote(QStringLiteral("Fresh"));
        QCOMPARE(fresh, dir.filePath(QStringLiteral("Fresh.md")));
        QVERIFY(QFileInfo::exists(fresh));
        const QString nested = vault.createLinkedNote(QStringLiteral("new/Inner"));
        QCOMPARE(nested, dir.filePath(QStringLiteral("new/Inner.md")));
        QVERIFY(QFileInfo::exists(nested));
        // Never outside the vault, nor hidden.
        QSignalSpy failed(&vault, &Vault::failed);
        QCOMPARE(vault.createLinkedNote(QStringLiteral("../Out")), QString());
        QCOMPARE(vault.createLinkedNote(QStringLiteral(".dot")), QString());
        QCOMPARE(failed.count(), 2);
        // One that exists is left as it is.
        QCOMPARE(vault.createLinkedNote(QStringLiteral("Plans")), top);
        QCOMPARE(read(top), QByteArray("top"));
    }

    void windowFollowsLinksAndClimbsIntoTheTitle() {
        QTemporaryDir dir;
        const QString ideas = dir.filePath(QStringLiteral("Ideas.md"));
        const QString home = dir.filePath(QStringLiteral("Home.md"));
        QVERIFY(write(ideas, "# Plans\n\nintro\n\n## Later on\n\nlater text\n"));
        QVERIFY(write(home, "see [[Ideas#Later on]]\nsecond [[Fresh|a new one]]\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;
        Outline outline;

        QQmlEngine engine;
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        engine.rootContext()->setContextProperty(QStringLiteral("outline"), &outline);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto *title = window->findChild<QQuickItem *>(QStringLiteral("noteTitle"));
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        QVERIFY(title && editor);
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, home), Q_ARG(QVariant, true));
        QTRY_COMPARE(tabs.currentPath(), home);
        QTRY_VERIFY(editor->property("text").toString().startsWith(QStringLiteral("see")));

        // Up from the second line stays in the text; from the first it goes
        // on into the title, and Down comes back to the first line.
        editor->forceActiveFocus();
        const QString text = editor->property("text").toString();
        editor->setProperty("cursorPosition", text.indexOf(QStringLiteral("second")) + 2);
        QCOMPARE(editor->property("cursorPosition").toInt(), 25);
        QTest::keyClick(window, Qt::Key_Up);
        QVERIFY(editor->hasActiveFocus());
        QCOMPARE(editor->property("cursorPosition").toInt(), 2);
        // Below where the caret was (the title's letters are larger), not at
        // either end.
        QTest::keyClick(window, Qt::Key_Up);
        QVERIFY(title->hasActiveFocus());
        QCOMPARE(title->property("text").toString(), QStringLiteral("Home"));
        QVERIFY(title->property("cursorPosition").toInt() > 0);
        QVERIFY(title->property("cursorPosition").toInt() <= 2);
        QTest::keyClick(window, Qt::Key_Down);
        QVERIFY(editor->hasActiveFocus());
        QVERIFY(editor->property("cursorPosition").toInt() > 0);
        QVERIFY(editor->property("cursorPosition").toInt() <= 2);
        // Shift+Up selects as ever.
        QTest::keyClick(window, Qt::Key_Up, Qt::ShiftModifier);
        QVERIFY(editor->hasActiveFocus());

        const auto clickAt = [&](int position, Qt::KeyboardModifiers modifiers) {
            QRectF box;
            QMetaObject::invokeMethod(editor, "positionToRectangle", Q_RETURN_ARG(QRectF, box),
                                      Q_ARG(int, position));
            const QPointF inside(box.x() + 2, box.y() + box.height() / 2);
            QTest::mouseClick(window, Qt::LeftButton, modifiers, editor->mapToScene(inside).toPoint());
            QTest::qWait(QGuiApplication::styleHints()->mouseDoubleClickInterval() + 50);
        };

        // Ctrl+click on a link only puts the caret there, to write in it.
        const int ideasLink = text.indexOf(QStringLiteral("Ideas"));
        clickAt(ideasLink + 1, Qt::ControlModifier);
        QCOMPARE(tabs.currentPath(), home);
        QVERIFY(qAbs(editor->property("cursorPosition").toInt() - (ideasLink + 1)) <= 1);

        // A click opens the note it names in a tab of its own, at the
        // heading it names; the caret in the note it was clicked in stays
        // where it was, not in the link.
        editor->setProperty("cursorPosition", 1);
        QTest::qWait(50);
        clickAt(ideasLink + 1, Qt::NoModifier);
        QTRY_COMPARE(tabs.currentPath(), ideas);
        QCOMPARE(tabs.count(), 2);
        const QString ideasText = read(ideas);
        QTRY_COMPARE(editor->property("cursorPosition").toInt(), int(ideasText.indexOf("Later on")));

        // Ctrl+Alt+Left goes back to where the link was followed from, and
        // Ctrl+Alt+Right on to where it led.
        QTest::keyClick(window, Qt::Key_Left, Qt::ControlModifier | Qt::AltModifier);
        QTRY_COMPARE(tabs.currentPath(), home);
        QTRY_COMPARE(editor->property("cursorPosition").toInt(), 1);
        QTest::keyClick(window, Qt::Key_Right, Qt::ControlModifier | Qt::AltModifier);
        QTRY_COMPARE(tabs.currentPath(), ideas);
        QTRY_COMPARE(editor->property("cursorPosition").toInt(), int(ideasText.indexOf("Later on")));
        // The mouse's back button too.
        QTest::mouseClick(window, Qt::BackButton, {}, QPoint(window->width() / 2, window->height() / 2));
        QTRY_COMPARE(tabs.currentPath(), home);

        // A note that isn't there yet is made, and opened.
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, home), Q_ARG(QVariant, false));
        QTRY_COMPARE(tabs.currentPath(), home);
        QTRY_VERIFY(editor->property("text").toString().startsWith(QStringLiteral("see")));
        clickAt(text.indexOf(QStringLiteral("a new one")) + 1, Qt::NoModifier);
        const QString fresh = dir.filePath(QStringLiteral("Fresh.md"));
        QTRY_COMPARE(tabs.currentPath(), fresh);
        QVERIFY(QFileInfo::exists(fresh));
        QCOMPARE(read(home), QByteArray("see [[Ideas#Later on]]\nsecond [[Fresh|a new one]]\n"));
    }

    void listsLinkTargetsAndHeadings() {
        QTemporaryDir dir;
        QVERIFY(write(dir.filePath(QStringLiteral("Plans.md")), "# Goals\n\n```\n# code\n```\n## Budget\n"));
        QVERIFY(write(dir.filePath(QStringLiteral("Work/Plans.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("Work/Day 2.txt")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("Work/Day 10.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral(".alibi/trash/Old.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("photo.png")), ""));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());

        QStringList listed;
        for (const QVariant &target : vault.linkTargets()) {
            const QVariantMap map = target.toMap();
            listed << map.value(QStringLiteral("name")).toString() + QLatin1Char('|')
                    + map.value(QStringLiteral("folder")).toString() + QLatin1Char('|')
                    + map.value(QStringLiteral("insert")).toString();
        }
        // By name, numbers as numbers; a name two notes share is written
        // with its folder.
        QCOMPARE(listed, (QStringList{QStringLiteral("Day 2|Work|Day 2"), QStringLiteral("Day 10|Work|Day 10"),
                                      QStringLiteral("Plans||Plans"), QStringLiteral("Plans|Work|Work/Plans")}));

        const QVariantList headings = vault.headingsOf(dir.filePath(QStringLiteral("Plans.md")));
        QCOMPARE(headings.size(), 2);
        QCOMPARE(headings.at(1).toMap().value(QStringLiteral("title")).toString(), QStringLiteral("Budget"));
        QVERIFY(vault.headingsOf(dir.filePath(QStringLiteral("photo.png"))).isEmpty());
    }

    void windowCompletesWikiLinks() {
        QTemporaryDir dir;
        const QString home = dir.filePath(QStringLiteral("Home.md"));
        QVERIFY(write(home, "x"));
        QVERIFY(write(dir.filePath(QStringLiteral("Plans.md")), "# Goals\n\n## Budget\n"));
        QVERIFY(write(dir.filePath(QStringLiteral("Airplane.md")), ""));
        QVERIFY(write(dir.filePath(QStringLiteral("Zoo.md")), ""));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;
        Outline outline;

        QQmlEngine engine;
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        engine.rootContext()->setContextProperty(QStringLiteral("outline"), &outline);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        QVERIFY(editor);
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, home), Q_ARG(QVariant, true));
        QTRY_COMPARE(tabs.currentPath(), home);
        QTRY_COMPARE(editor->property("text").toString(), QStringLiteral("x"));
        auto *picker = editor->findChild<QObject *>(QStringLiteral("linkPicker"));
        QVERIFY(picker);
        const auto text = [&] { return editor->property("text").toString(); };
        const auto offered = [&] {
            QStringList names;
            for (const QVariant &entry : picker->property("entries").toList())
                names << entry.toMap().value(QStringLiteral("name")).toString();
            return names;
        };
        editor->forceActiveFocus();
        editor->setProperty("cursorPosition", 1);

        // "[[" opens the list, which narrows as the name is typed: names
        // starting so first, then any containing it.
        typeIn(window, QStringLiteral(" [["));
        QCOMPARE(text(), QStringLiteral("x [[]]"));
        QTRY_VERIFY(picker->property("visible").toBool());
        QCOMPARE(offered(), (QStringList{QStringLiteral("Airplane"), QStringLiteral("Home"),
                                         QStringLiteral("Plans"), QStringLiteral("Zoo")}));
        typeIn(window, QStringLiteral("pla"));
        QTRY_COMPARE(offered(), (QStringList{QStringLiteral("Plans"), QStringLiteral("Airplane")}));
        // Down, then Up wrapping round, and Enter takes the one in hand,
        // closing the link with the caret after it.
        QTest::keyClick(window, Qt::Key_Down);
        QTest::keyClick(window, Qt::Key_Up);
        QTest::keyClick(window, Qt::Key_Up);
        QCOMPARE(picker->property("current").toInt(), 1);
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(text(), QStringLiteral("x [[Airplane]]"));
        QCOMPARE(editor->property("cursorPosition").toInt(), int(text().length()));
        QTRY_VERIFY(!picker->property("visible").toBool());

        // After a "#", the headings of the note named; Tab takes one too.
        typeIn(window, QStringLiteral(" [[Plans#bu"));
        QTRY_COMPARE(offered(), QStringList{QStringLiteral("Budget")});
        QTest::keyClick(window, Qt::Key_Tab);
        QCOMPARE(text(), QStringLiteral("x [[Airplane]] [[Plans#Budget]]"));

        // Nothing fits: no list. Escape puts it away for this link, without
        // the key going anywhere else.
        typeIn(window, QStringLiteral(" [[qq"));
        QTest::qWait(50);
        QVERIFY(!picker->property("visible").toBool());
        for (int i = 0; i < 2; ++i)
            QTest::keyClick(window, Qt::Key_Backspace);
        QTRY_VERIFY(picker->property("visible").toBool());
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!picker->property("visible").toBool());
        QTest::keyClick(window, 'z');
        QTest::qWait(50);
        QVERIFY(!picker->property("visible").toBool());
        QCOMPARE(text(), QStringLiteral("x [[Airplane]] [[Plans#Budget]] [[z]]"));
        // Enter, with the list away, is Enter again.
        QTest::keyClick(window, Qt::Key_End);
        QTest::keyClick(window, Qt::Key_Return);
        QVERIFY(text().endsWith(QLatin1Char('\n')));
    }

    void windowOpensDroppedFiles() {
        QTemporaryDir dir;
        const QString inside = dir.filePath(QStringLiteral("in.md"));
        QVERIFY(write(inside, "inside\n"));
        QTemporaryDir elsewhere;
        const QString letter = elsewhere.filePath(QStringLiteral("letter.txt"));
        const QString notes = elsewhere.filePath(QStringLiteral("notes"));
        const QString picture = elsewhere.filePath(QStringLiteral("picture.png"));
        QVERIFY(write(letter, "dear vault\n"));
        QVERIFY(write(notes, "no extension, still text\n"));
        QVERIFY(write(picture, QByteArray("\x89PNG\r\n\x1a\n\0\0\0\rIHDR", 16)));
        QVERIFY(QDir(elsewhere.path()).mkdir(QStringLiteral("folder")));
        QVERIFY(Vault::isTextFile(letter) && Vault::isTextFile(notes));
        QVERIFY(!Vault::isTextFile(picture) && !Vault::isTextFile(elsewhere.filePath(QStringLiteral("folder"))));

        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;
        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                         QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1200, 800);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        auto *drop = window->findChild<QQuickItem *>(QStringLiteral("fileDrop"));
        QVERIFY(drop);

        // Files dragged in from outside, as a file manager does: over the
        // page, then over the sidebar's notes, then let go there.
        const auto dropFiles = [&](const QStringList &paths, QPoint at) {
            QMimeData data;
            QList<QUrl> urls;
            for (const QString &path : paths)
                urls << QUrl::fromLocalFile(path);
            data.setUrls(urls);
            QDragEnterEvent enter(at, Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
            QGuiApplication::sendEvent(window, &enter);
            QDragMoveEvent move(at, Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
            QGuiApplication::sendEvent(window, &move);
            const bool shown = drop->property("containsDrag").toBool();
            QDropEvent dropped(at, Qt::CopyAction, &data, Qt::LeftButton, Qt::NoModifier);
            QGuiApplication::sendEvent(window, &dropped);
            QTest::qWait(50);
            return shown;
        };

        // One text file: its own tab, in front, with the copy-in offer.
        QVERIFY(dropFiles({letter}, QPoint(800, 400)));
        QTRY_COMPARE(backend.fileUrl(), QUrl::fromLocalFile(letter));
        QCOMPARE(tabs.paths(), QStringList{letter});
        QVERIFY(!drop->property("containsDrag").toBool());
        auto *section = window->findChild<QQuickItem *>(QStringLiteral("outsideSection"));
        QVERIFY(section && section->isVisible());

        // Several at once, on the sidebar: each text file a tab, the last in
        // front; a picture and a folder are left out, and the footer says so.
        QVERIFY(dropFiles({inside, picture, notes, elsewhere.filePath(QStringLiteral("folder"))}, QPoint(100, 300)));
        QTRY_COMPARE(backend.fileUrl(), QUrl::fromLocalFile(notes));
        QCOMPARE(tabs.paths(), (QStringList{letter, inside, notes}));
        QCOMPARE(backend.status(), QStringLiteral("picture.png, folder weren't opened: Alibi opens text files."));

        // Dropping a note that is open goes to its tab.
        QVERIFY(dropFiles({letter}, QPoint(800, 400)));
        QTRY_COMPARE(backend.fileUrl(), QUrl::fromLocalFile(letter));
        QCOMPARE(tabs.count(), 3);

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

    // Alt+Left and Alt+Right step from the page to the notes and the
    // outline and back; a panel that was closed opens for the visit only.
    void altArrowsStepBetweenThePanels() {
        QTemporaryDir dir;
        const QString a = dir.filePath(QStringLiteral("a.md")), b = dir.filePath(QStringLiteral("b.md"));
        QVERIFY(write(a, "# One\nalpha\n\n## Two\nbeta\n\n## Three\ngamma\n"));
        QVERIFY(write(b, "second\n"));
        SyncthingProvider sync;
        Vault vault(&sync);
        vault.setPath(dir.path());
        TabList tabs;
        Backend backend;
        QQmlEngine engine;
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                    QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        engine.rootContext()->setContextProperty(QStringLiteral("vault"), &vault);
        engine.rootContext()->setContextProperty(QStringLiteral("tabs"), &tabs);
        Outline outline;
        engine.rootContext()->setContextProperty(QStringLiteral("outline"), &outline);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->resize(1400, 820);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, a), Q_ARG(QVariant, false));
        QTRY_COMPARE(tabs.currentPath(), a);
        auto *editor = window->findChild<QQuickItem *>(QStringLiteral("sourceEditor"));
        QVERIFY(editor);
        QTRY_VERIFY(editor->hasActiveFocus());
        const auto area = [&] {
            QVariant result;
            QMetaObject::invokeMethod(window, "keyboardArea", Q_RETURN_ARG(QVariant, result));
            return result.toString();
        };

        // Both panels closed: Alt+Right opens the outline for a visit, on
        // the heading being written; Down and Enter go to the next one, and
        // the outline closes again behind the caret.
        window->setProperty("sidebarOpen", false);
        window->setProperty("outlineOpen", false);
        editor->setProperty("cursorPosition", int(backend.documentText().indexOf("beta")));
        QTest::qWait(500); // the outline follows the text after a pause
        QTest::keyClick(window, Qt::Key_Right, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("outline"));
        QVERIFY(window->property("outlineOpen").toBool());
        auto *list = window->findChild<QQuickItem *>(QStringLiteral("outlineList"));
        QVERIFY(list);
        QCOMPARE(list->property("currentIndex").toInt(), 1);
        QTest::keyClick(window, Qt::Key_Down);
        QTest::keyClick(window, Qt::Key_Return);
        QTRY_COMPARE(area(), QStringLiteral("page"));
        QCOMPARE(editor->property("cursorPosition").toInt(), int(backend.documentText().indexOf("Three")));
        QTRY_VERIFY(!window->property("outlineOpen").toBool());

        // Alt+Left to the notes and Alt+Right back: the caret where it was,
        // the notes closed again. Alt+Left in the notes goes nowhere.
        editor->setProperty("cursorPosition", 3);
        QTest::keyClick(window, Qt::Key_Left, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("notes"));
        QVERIFY(window->property("sidebarOpen").toBool());
        QTest::keyClick(window, Qt::Key_Left, Qt::AltModifier);
        QCOMPARE(area(), QStringLiteral("notes"));
        QTest::keyClick(window, Qt::Key_Right, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("page"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 3);
        QTRY_VERIFY(!window->property("sidebarOpen").toBool());

        // Opening a note from the notes counts as going back to the page.
        QTest::keyClick(window, Qt::Key_Left, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("notes"));
        auto *tree = window->findChild<QQuickItem *>(QStringLiteral("vaultTree"));
        QVERIFY(tree);
        tree->setProperty("currentIndex", vault.rowOf(b));
        QTest::keyClick(window, Qt::Key_Return);
        QTRY_COMPARE(tabs.currentPath(), b);
        QTRY_COMPARE(area(), QStringLiteral("page"));
        QTRY_VERIFY(!window->property("sidebarOpen").toBool());

        // A panel that was open stays open, and Escape also comes back.
        window->setProperty("outlineOpen", true);
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, a), Q_ARG(QVariant, false));
        QTRY_COMPARE(tabs.currentPath(), a);
        QTRY_VERIFY(editor->hasActiveFocus());
        QTest::keyClick(window, Qt::Key_Right, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("outline"));
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_COMPARE(area(), QStringLiteral("page"));
        QVERIFY(window->property("outlineOpen").toBool());

        // Whatever the keyboard lands on comes into view, however the lists
        // and the page were scrolled with the mouse before.
        QString longNote;
        for (int i = 0; i < 60; ++i)
            longNote += QStringLiteral("## Heading %1\nsome text\n\n").arg(i);
        const QString c = dir.filePath(QStringLiteral("c.md"));
        QVERIFY(write(c, longNote.toUtf8()));
        for (int i = 0; i < 60; ++i)
            QVERIFY(write(dir.filePath(QStringLiteral("n%1.md").arg(i, 2, 10, QLatin1Char('0'))), "x\n"));
        QMetaObject::invokeMethod(window, "openNote", Q_ARG(QVariant, c), Q_ARG(QVariant, false));
        QTRY_COMPARE(tabs.currentPath(), c);
        QTRY_VERIFY(editor->hasActiveFocus());
        editor->setProperty("cursorPosition", 0);
        QTest::qWait(500);
        QTRY_COMPARE(list->property("count").toInt(), 60);
        const auto inView = [](QQuickItem *view) {
            auto *row = view->property("currentItem").value<QQuickItem *>();
            const qreal top = view->property("contentY").toReal();
            return row && row->y() >= top - 1 && row->y() + row->height() <= top + view->height() + 1;
        };
        const auto scrollToEnd = [](QQuickItem *view) {
            view->setProperty("contentY", view->property("contentHeight").toReal() - view->height());
        };
        scrollToEnd(list);
        QTest::keyClick(window, Qt::Key_Right, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("outline"));
        QCOMPARE(list->property("currentIndex").toInt(), 0);
        QTRY_VERIFY(inView(list));
        QTest::keyClick(window, Qt::Key_End);
        QTRY_VERIFY(inView(list));
        QTest::keyClick(window, Qt::Key_Home);
        QTRY_VERIFY(inView(list));

        // Back on the page, with the page scrolled away from the caret.
        auto *page = window->findChild<QQuickItem *>(QStringLiteral("editorScroll"));
        QVERIFY(page);
        scrollToEnd(page);
        QVERIFY(page->property("contentY").toReal() > 500);
        QTest::keyClick(window, Qt::Key_Left, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("page"));
        QTRY_VERIFY(page->property("contentY").toReal() < 100);

        // The notes too: the open note's row, with the list at its end.
        QTRY_VERIFY(tree->property("count").toInt() > 60);
        scrollToEnd(tree);
        QTest::keyClick(window, Qt::Key_Left, Qt::AltModifier);
        QTRY_COMPARE(area(), QStringLiteral("notes"));
        QCOMPARE(tree->property("currentIndex").toInt(), vault.rowOf(c));
        QTRY_VERIFY(inView(tree));
    }

    // The page's right-click menu: it ticks what is so at the caret, and
    // its entries (mouse or keyboard) turn the line into something else.
    void pageMenuTicksAndTurnsLines() {
        Backend backend;
        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                    QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));
        auto *editor = qobject_cast<QQuickItem *>(window->findChild<QObject *>(QStringLiteral("sourceEditor")));
        QObject *menu = window->findChild<QObject *>(QStringLiteral("pageMenu"));
        QVERIFY(editor && menu);
        QMetaObject::invokeMethod(editor, "forceActiveFocus");
        const auto text = [&] { return editor->property("text").toString(); };
        editor->setProperty("text", QStringLiteral("Some **bold** words\n- [ ] milk\nplain"));

        // A right click in "bold" puts the caret there, and Bold is ticked.
        editor->setProperty("cursorPosition", 0);
        const int bold = text().indexOf(QStringLiteral("bold")) + 2;
        QRectF rect;
        QMetaObject::invokeMethod(editor, "positionToRectangle", Q_RETURN_ARG(QRectF, rect), Q_ARG(int, bold));
        QTest::mouseClick(window, Qt::RightButton, {}, editor->mapToScene(rect.center()).toPoint());
        QTRY_VERIFY(menu->property("visible").toBool());
        QCOMPARE(editor->property("cursorPosition").toInt(), bold);
        QVERIFY(menu->property("styled").toMap().value(QStringLiteral("bold")).toBool());
        QVERIFY(!menu->property("styled").toMap().value(QStringLiteral("italic")).toBool());
        // Nothing selected: Cut and Copy are greyed out.
        auto *copy = qobject_cast<QQuickItem *>(window->findChild<QObject *>(QStringLiteral("menuCopy")));
        QVERIFY(copy);
        QVERIFY(!copy->isEnabled());
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!menu->property("visible").toBool());

        // With "bold" selected, the Copy button copies it and closes the menu.
        QMetaObject::invokeMethod(editor, "select", Q_ARG(int, bold - 2), Q_ARG(int, bold + 2));
        QTest::mouseClick(window, Qt::RightButton, {}, editor->mapToScene(rect.center()).toPoint());
        QTRY_VERIFY(menu->property("visible").toBool());
        QCOMPARE(editor->property("selectedText").toString(), QStringLiteral("bold"));
        QTRY_VERIFY(copy->isEnabled());
        QTest::mouseClick(window, Qt::LeftButton, {}, copy->mapToScene(QPointF(copy->width() / 2, copy->height() / 2)).toPoint());
        QTRY_VERIFY(!menu->property("visible").toBool());
        QCOMPARE(QGuiApplication::clipboard()->text(), QStringLiteral("bold"));

        // From the keyboard on the todo: Turn line into › Numbered list.
        editor->setProperty("cursorPosition", text().indexOf(QStringLiteral("milk")));
        QTest::keyClick(window, Qt::Key_F10, Qt::ShiftModifier);
        QTRY_VERIFY(menu->property("visible").toBool());
        QCOMPARE(menu->property("kind").toMap().value(QStringLiteral("list")).toString(), QStringLiteral("todo"));
        for (int i = 0; i < 4; ++i)               // up round to Code block, Quote, Todo, Numbered list
            QTest::keyClick(window, Qt::Key_Up);
        QTest::keyClick(window, Qt::Key_Return);
        QTRY_COMPARE(text(), QStringLiteral("Some **bold** words\n1. milk\nplain"));
        QTRY_VERIFY(!menu->property("visible").toBool());

        // The last entry, Code block, fences the line, and again takes the fence away.
        for (int round = 0; round < 2; ++round) {
            editor->setProperty("cursorPosition", text().indexOf(QStringLiteral("plain")));
            QTest::keyClick(window, Qt::Key_F10, Qt::ShiftModifier);
            QTRY_VERIFY(menu->property("visible").toBool());
            QTest::keyClick(window, Qt::Key_Up);
            QTest::keyClick(window, Qt::Key_Return);
            QTRY_COMPARE(text(), round == 0 ? QStringLiteral("Some **bold** words\n1. milk\n```\nplain\n```")
                                            : QStringLiteral("Some **bold** words\n1. milk\nplain"));
            QTRY_VERIFY(!menu->property("visible").toBool());
        }
        QVERIFY2(warnings.isEmpty() || std::all_of(warnings.cbegin(), warnings.cend(), [](const QString &w) {
                     return w.contains(QStringLiteral("visibility")); }), qPrintable(warnings.join('\n')));
    }

    void helpersWriteTodosAndHeadings() {
        Backend backend;
        QQmlEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const QQmlError &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty(QStringLiteral("backend"), &backend);
        // Folio's Theme, on its fallback palette: no Omarchy theme, no Hyprland.
        Theme folioTheme(QStringLiteral("/nonexistent/theme"), nullptr, QStringLiteral("/bin/false"),
                    QStringLiteral("/nonexistent/socket"));
        engine.rootContext()->setContextProperty(QStringLiteral("theme"), &folioTheme);
        QQmlComponent component(&engine, QUrl::fromLocalFile(QFINDTESTDATA("../src/Main.qml")));
        QVERIFY2(component.isReady(), qPrintable(component.errorString()));
        QScopedPointer<QObject> object(component.create());
        auto *window = qobject_cast<QQuickWindow *>(object.data());
        QVERIFY(window);
        window->show();
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));
        QObject *editor = window->findChild<QObject *>(QStringLiteral("sourceEditor"));
        QVERIFY(editor);
        QMetaObject::invokeMethod(editor, "forceActiveFocus");
        const auto text = [&] { return editor->property("text").toString(); };
        const auto put = [&](const QString &content, int caret) {
            editor->setProperty("text", content);
            editor->setProperty("cursorPosition", caret);
        };

        // Enter after a todo opens the next box, unticked; after an empty one
        // it ends the list.
        put(QStringLiteral("- [x] milk"), 10);
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(text(), QStringLiteral("- [x] milk\n- [ ] "));
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(text(), QStringLiteral("- [x] milk\n"));
        put(QStringLiteral("  3. [ ] three"), 14);
        QTest::keyClick(window, Qt::Key_Return);
        QCOMPARE(text(), QStringLiteral("  3. [ ] three\n  4. [ ] "));

        // Ctrl+Enter: a line becomes a todo, then ticks and unticks, and the
        // caret stays by the same word.
        put(QStringLiteral("buy bread"), 4);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [ ] buy bread"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 10);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [x] buy bread"));
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [ ] buy bread"));
        put(QStringLiteral("* item"), 6);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("* [ ] item"));

        // Several lines at once, blank ones left alone, in one undo step.
        put(QStringLiteral("one\n\ntwo"), 0);
        QMetaObject::invokeMethod(editor, "select", Q_ARG(int, 0), Q_ARG(int, 8));
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [ ] one\n\n- [ ] two"));
        QMetaObject::invokeMethod(editor, "undo");
        QCOMPARE(text(), QStringLiteral("one\n\ntwo"));

        // By default a ticked todo stays where it is.
        QVERIFY(!window->property("settleTodos").toBool());
        put(QStringLiteral("- [ ] a\n- [ ] b\n- [x] old"), 6);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [x] a\n- [ ] b\n- [x] old"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 6);

        // With the setting on, a ticked todo goes to the bottom of its list,
        // what's nested under it along; the caret stays on its line, where
        // the next todo comes up.
        window->setProperty("settleTodos", true);
        put(QStringLiteral("- [ ] a\n- [ ] b\n  - b's note\n- [x] old\n\nafter"), 6);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [ ] b\n  - b's note\n- [x] old\n- [x] a\n\nafter"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 6);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [x] old\n- [x] a\n- [x] b\n  - b's note\n\nafter"));
        // Unticked, it goes up to the end of the open ones (here, the top).
        put(text(), int(text().indexOf(QStringLiteral("- [x] b"))) + 6);
        QTest::keyClick(window, Qt::Key_Return, Qt::ControlModifier);
        QCOMPARE(text(), QStringLiteral("- [ ] b\n  - b's note\n- [x] old\n- [x] a\n\nafter"));
        // Each, moves and all, is one step to undo.
        QMetaObject::invokeMethod(editor, "undo");
        QCOMPARE(text(), QStringLiteral("- [x] old\n- [x] a\n- [x] b\n  - b's note\n\nafter"));

        // Brackets and backticks come in pairs; the closing one typed steps
        // over its partner, and Backspace in an empty pair takes both.
        put(QString(), 0);
        QTest::keyClick(window, '[');
        QCOMPARE(text(), QStringLiteral("[]"));
        QTest::keyClick(window, '[');
        QCOMPARE(text(), QStringLiteral("[[]]"));
        QCOMPARE(editor->property("cursorPosition").toInt(), 2);
        QTest::keyClick(window, Qt::Key_Backspace);
        QCOMPARE(text(), QStringLiteral("[]"));
        QTest::keyClick(window, Qt::Key_Backspace);
        QCOMPARE(text(), QString());
        const QStringList typedAsIs{QStringLiteral("- [ ] milk"), QStringLiteral("[a](b) and `c`"),
                                    QStringLiteral("```")};
        for (const QString &typed : typedAsIs) {
            put(QString(), 0);
            typeIn(window, typed);
            QCOMPARE(text(), typed);
            QCOMPARE(editor->property("cursorPosition").toInt(), int(typed.length()));
        }
        // "[" after a list item's marker makes a todo at once, whatever the
        // marker and indent; typed out whole, the box comes out the same.
        const QList<QPair<QString, QString>> todos{
            {QStringLiteral("- [milk"), QStringLiteral("- [ ] milk")},
            {QStringLiteral("  * [eggs"), QStringLiteral("  * [ ] eggs")},
            {QStringLiteral("3. [tea"), QStringLiteral("3. [ ] tea")},
            {QStringLiteral("- [ ] bread"), QStringLiteral("- [ ] bread")},
            {QStringLiteral("not - [a"), QStringLiteral("not - [a]")}};
        for (const auto &todo : todos) {
            put(QString(), 0);
            typeIn(window, todo.first);
            QCOMPARE(text(), todo.second);
        }
        // One step to undo.
        put(QStringLiteral("- "), 2);
        QTest::keyClick(window, '[');
        QMetaObject::invokeMethod(editor, "undo");
        QCOMPARE(text(), QStringLiteral("- "));

        // Not in front of a word; around a selection.
        put(QStringLiteral("word"), 0);
        QTest::keyClick(window, '(');
        QCOMPARE(text(), QStringLiteral("(word"));
        put(QStringLiteral("word"), 0);
        QMetaObject::invokeMethod(editor, "select", Q_ARG(int, 0), Q_ARG(int, 4));
        QTest::keyClick(window, '(');
        QCOMPARE(text(), QStringLiteral("(word)"));
        QCOMPARE(editor->property("selectedText").toString(), QStringLiteral("word"));

        // Ctrl+Alt+number sets the heading level; the same one again undoes it.
        put(QStringLiteral("Title"), 2);
        QTest::keyClick(window, Qt::Key_2, Qt::ControlModifier | Qt::AltModifier);
        QCOMPARE(text(), QStringLiteral("## Title"));
        QTest::keyClick(window, Qt::Key_1, Qt::ControlModifier | Qt::AltModifier);
        QCOMPARE(text(), QStringLiteral("# Title"));
        QTest::keyClick(window, Qt::Key_1, Qt::ControlModifier | Qt::AltModifier);
        QCOMPARE(text(), QStringLiteral("Title"));
        put(QStringLiteral("### Deep"), 8);
        QTest::keyClick(window, Qt::Key_0, Qt::ControlModifier | Qt::AltModifier);
        QCOMPARE(text(), QStringLiteral("Deep"));

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join(QLatin1Char('\n'))));
    }

private:
    QTemporaryDir m_home;
};

QTEST_MAIN(VaultTest)
#include "vault_tests.moc"
