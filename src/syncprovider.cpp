#include "syncprovider.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QRegularExpression>
#include <QStandardPaths>
#include <QUrlQuery>
#include <QXmlStreamReader>

#include <functional>
#include <memory>

void SyncProvider::setStatus(const QString &state, const QStringList &devices, const QStringList &online,
                             const QString &problem) {
    const bool synced = state == QStringLiteral("idle");
    if (synced)
        m_lastSynced = QDateTime::currentDateTime();
    if (state == m_state && devices == m_devices && online == m_devicesOnline && problem == m_problem && !synced)
        return;
    m_state = state;
    m_devices = devices;
    m_devicesOnline = online;
    m_problem = problem;
    emit statusChanged();
}

SyncthingProvider::SyncthingProvider(QObject *parent, const QString &configPath)
    : SyncProvider(parent), m_configPath(configPath.isEmpty() ? defaultConfigPath() : configPath) {
    // Events come in bursts (a scan, then a pull, then a summary): ask for
    // the state once the burst has settled.
    m_refreshTimer.setSingleShot(true);
    m_refreshTimer.setInterval(300);
    connect(&m_refreshTimer, &QTimer::timeout, this, &SyncthingProvider::refresh);
    m_retryTimer.setSingleShot(true);
    connect(&m_retryTimer, &QTimer::timeout, this, &SyncthingProvider::connectToSyncthing);
}

QString SyncthingProvider::defaultConfigPath() {
    // Syncthing 1.27 and later keep it in the state folder; older ones in
    // the config folder.
    const QString state = QDir::homePath() + QStringLiteral("/.local/state/syncthing/config.xml");
    if (QFileInfo::exists(state))
        return state;
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation)
        + QStringLiteral("/syncthing/config.xml");
}

QString SyncthingProvider::conflictOriginal(const QString &fileName) const {
    // The device part is the first seven characters of a device ID. It names
    // the device that made the conflicting change, which is not always the
    // one whose text the copy holds, so Alibi never reads anything into it.
    static const QRegularExpression conflict(
        QStringLiteral("^(.*)\\.sync-conflict-\\d{8}-\\d{6}-[A-Z0-9]{7}(\\.[^.]*)?$"));
    const QRegularExpressionMatch match = conflict.match(fileName);
    if (!match.hasMatch() || match.captured(1).isEmpty())
        return {};
    return match.captured(1) + match.captured(2);
}

SyncthingProvider::Config SyncthingProvider::readConfig(const QString &configPath, const QString &folderPath) {
    Config config;
    QFile file(configPath);
    if (!file.open(QIODevice::ReadOnly))
        return config;
    const QString wanted = QDir::cleanPath(folderPath);
    bool tls = false;
    QString inFolder;
    QXmlStreamReader xml(&file);
    // Elements by depth: configuration > gui/folder/device > address/apikey/device.
    QStringList path;
    while (!xml.atEnd()) {
        xml.readNext();
        if (xml.isStartElement()) {
            const QString name = xml.name().toString();
            const QXmlStreamAttributes attributes = xml.attributes();
            const QString parent = path.isEmpty() ? QString() : path.last();
            if (path.size() == 1 && name == QStringLiteral("gui")) {
                tls = attributes.value(QStringLiteral("tls")) == QStringLiteral("true");
            } else if (path.size() == 1 && name == QStringLiteral("folder")) {
                QString folder = attributes.value(QStringLiteral("path")).toString();
                if (folder.startsWith(QStringLiteral("~/")))
                    folder = QDir::homePath() + folder.mid(1);
                inFolder = !folder.isEmpty() && QDir::cleanPath(folder) == wanted
                    ? attributes.value(QStringLiteral("id")).toString()
                    : QString();
                if (!inFolder.isEmpty())
                    config.folderId = inFolder;
            } else if (path.size() == 2 && parent == QStringLiteral("folder") && name == QStringLiteral("device")
                       && !inFolder.isEmpty()) {
                config.folderDevices << attributes.value(QStringLiteral("id")).toString();
            } else if (path.size() == 1 && name == QStringLiteral("device")) {
                config.deviceNames.insert(attributes.value(QStringLiteral("id")).toString(),
                                          attributes.value(QStringLiteral("name")).toString());
            } else if (path.size() == 2 && parent == QStringLiteral("gui")
                       && (name == QStringLiteral("address") || name == QStringLiteral("apikey"))) {
                (name == QStringLiteral("address") ? config.address : config.apiKey) = xml.readElementText();
                // readElementText() consumed the end element, so the path
                // never took this one on.
                continue;
            }
            path << name;
        } else if (xml.isEndElement()) {
            if (!path.isEmpty())
                path.removeLast();
            if (path.size() == 1)
                inFolder.clear();
        }
    }
    if (!config.address.isEmpty() && !config.address.contains(QStringLiteral("://"))) {
        // A wildcard address listens everywhere, this machine included.
        QString address = config.address;
        address.replace(QStringLiteral("0.0.0.0"), QStringLiteral("127.0.0.1"));
        config.address = (tls ? QStringLiteral("https://") : QStringLiteral("http://")) + address;
    }
    return config;
}

void SyncthingProvider::setFolder(const QString &path) {
    m_folder = path;
    connectToSyncthing();
}

QNetworkReply *SyncthingProvider::get(const QString &path, int timeoutMs) {
    QNetworkRequest request(QUrl(m_config.address + path));
    request.setRawHeader("X-API-Key", m_config.apiKey.toUtf8());
    request.setTransferTimeout(timeoutMs);
    return m_network.get(request);
}

void SyncthingProvider::retryLater() {
    // Syncthing may be starting, restarting or stopped; look again, less and
    // less often, rather than give up.
    m_retryTimer.start(m_retryDelay);
    m_retryDelay = qMin(m_retryDelay * 2, 60000);
}

void SyncthingProvider::connectToSyncthing() {
    ++m_generation;
    if (m_events)
        m_events->abort();
    m_config = readConfig(m_configPath, m_folder);
    if (m_config.address.isEmpty() || m_config.apiKey.isEmpty()) {
        setStatus(QStringLiteral("off"), {}, {});
        return;
    }
    if (m_config.folderId.isEmpty()) {
        // Syncthing runs, but not for this folder.
        setStatus(QStringLiteral("off"), {}, {});
        return;
    }
    const int generation = m_generation;
    QNetworkReply *reply = get(QStringLiteral("/rest/system/status"), 5000);
    connect(reply, &QNetworkReply::finished, this, [this, reply, generation] {
        reply->deleteLater();
        if (generation != m_generation)
            return;
        if (reply->error() != QNetworkReply::NoError) {
            setStatus(QStringLiteral("unavailable"), {}, {}, reply->errorString());
            retryLater();
            return;
        }
        m_retryDelay = 2000;
        m_myId = QJsonDocument::fromJson(reply->readAll()).object().value(QStringLiteral("myID")).toString();
        m_lastEvent = 0;
        refresh();
        listen();
    });
}

void SyncthingProvider::refresh() {
    const int generation = m_generation;
    // The folder's own state, who is connected, and for each connected
    // device whether it has everything: three kinds of answer, gathered
    // before deciding.
    struct Gathered {
        QJsonObject folder;
        QJsonObject connections;
        QHash<QString, double> completion;
        int waiting = 0;
        bool failed = false;
        QString problem;
    };
    auto gathered = std::make_shared<Gathered>();
    QStringList others;
    for (const QString &device : std::as_const(m_config.folderDevices))
        if (device != m_myId)
            others << device;

    const auto decide = [this, gathered, others, generation] {
        if (generation != m_generation || --gathered->waiting > 0)
            return;
        if (gathered->failed) {
            setStatus(QStringLiteral("unavailable"), {}, {}, gathered->problem);
            retryLater();
            return;
        }
        QStringList names, online;
        bool behind = false;
        const QJsonObject connections = gathered->connections.value(QStringLiteral("connections")).toObject();
        for (const QString &device : others) {
            const QString name = m_config.deviceNames.value(device, device.left(7));
            names << name;
            if (connections.value(device).toObject().value(QStringLiteral("connected")).toBool()) {
                online << name;
                if (gathered->completion.value(device, 100) < 100)
                    behind = true;
            }
        }
        const QString folderState = gathered->folder.value(QStringLiteral("state")).toString();
        const int errors = gathered->folder.value(QStringLiteral("errors")).toInt()
            + gathered->folder.value(QStringLiteral("pullErrors")).toInt();
        const bool busy = folderState.startsWith(QStringLiteral("sync")) || folderState == QStringLiteral("scanning")
            || (!online.isEmpty() && gathered->folder.value(QStringLiteral("needTotalItems")).toInt() > 0);
        if (folderState == QStringLiteral("error") || errors > 0)
            setStatus(QStringLiteral("error"), names, online, gathered->folder.value(QStringLiteral("error")).toString());
        else if (online.isEmpty())
            setStatus(QStringLiteral("offline"), names, online);
        else if (busy || behind)
            setStatus(QStringLiteral("syncing"), names, online);
        else
            setStatus(QStringLiteral("idle"), names, online);
    };

    const auto fetch = [this, gathered, decide](const QString &path, const std::function<void(const QJsonObject &)> &take) {
        ++gathered->waiting;
        QNetworkReply *reply = get(path, 10000);
        connect(reply, &QNetworkReply::finished, this, [reply, gathered, decide, take] {
            reply->deleteLater();
            if (reply->error() != QNetworkReply::NoError) {
                gathered->failed = true;
                gathered->problem = reply->errorString();
            } else {
                take(QJsonDocument::fromJson(reply->readAll()).object());
            }
            decide();
        });
    };

    const QString folder = QString::fromUtf8(QUrl::toPercentEncoding(m_config.folderId));
    // One more than the requests, released below, so no answer decides
    // before every request is out.
    ++gathered->waiting;
    fetch(QStringLiteral("/rest/db/status?folder=") + folder,
          [gathered](const QJsonObject &object) { gathered->folder = object; });
    fetch(QStringLiteral("/rest/system/connections"),
          [gathered](const QJsonObject &object) { gathered->connections = object; });
    for (const QString &device : std::as_const(others)) {
        fetch(QStringLiteral("/rest/db/completion?folder=%1&device=%2").arg(folder, device),
              [gathered, device](const QJsonObject &object) {
                  gathered->completion.insert(device, object.value(QStringLiteral("completion")).toDouble(100));
              });
    }
    decide();
}

void SyncthingProvider::listen() {
    const int generation = m_generation;
    QUrlQuery query;
    query.addQueryItem(QStringLiteral("since"), QString::number(m_lastEvent));
    query.addQueryItem(QStringLiteral("timeout"), QStringLiteral("60"));
    query.addQueryItem(QStringLiteral("events"),
                       QStringLiteral("StateChanged,FolderCompletion,FolderSummary,FolderErrors,"
                                      "DeviceConnected,DeviceDisconnected,DevicePaused,DeviceResumed"));
    m_events = get(QStringLiteral("/rest/events?") + query.toString(QUrl::FullyEncoded), 75000);
    connect(m_events, &QNetworkReply::finished, this, [this, reply = m_events, generation] {
        reply->deleteLater();
        if (generation != m_generation)
            return;
        if (reply->error() != QNetworkReply::NoError) {
            setStatus(QStringLiteral("unavailable"), m_devices, {}, reply->errorString());
            retryLater();
            return;
        }
        const QJsonArray events = QJsonDocument::fromJson(reply->readAll()).array();
        for (const QJsonValue &event : events)
            m_lastEvent = qMax(m_lastEvent, qint64(event.toObject().value(QStringLiteral("id")).toInteger()));
        if (!events.isEmpty())
            m_refreshTimer.start();
        listen();
    });
}
