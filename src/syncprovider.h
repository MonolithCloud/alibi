#pragma once

#include <QDateTime>
#include <QHash>
#include <QNetworkAccessManager>
#include <QObject>
#include <QPointer>
#include <QString>
#include <QStringList>
#include <QTimer>

class QNetworkReply;

// What Alibi needs to know about whatever keeps the vault in sync with other
// devices. The vault and the window only talk to this interface, so the tool
// behind it (Syncthing today, perhaps an embedded one later) can be swapped
// without touching them.
class SyncProvider : public QObject {
    Q_OBJECT
    // "off" (no sync for this vault), "unavailable" (the sync tool isn't
    // reachable), "offline" (no other device connected), "syncing", "idle"
    // (everything is up to date) or "error". The window words it.
    Q_PROPERTY(QString state READ state NOTIFY statusChanged)
    // The other devices that share the vault, and those connected right now.
    Q_PROPERTY(QStringList devices READ devices NOTIFY statusChanged)
    Q_PROPERTY(QStringList devicesOnline READ devicesOnline NOTIFY statusChanged)
    // When the vault was last seen fully in sync, or invalid.
    Q_PROPERTY(QDateTime lastSynced READ lastSynced NOTIFY statusChanged)
    // A short description of what went wrong, in the tool's own words.
    Q_PROPERTY(QString problem READ problem NOTIFY statusChanged)

public:
    using QObject::QObject;

    QString state() const { return m_state; }
    QStringList devices() const { return m_devices; }
    QStringList devicesOnline() const { return m_devicesOnline; }
    QDateTime lastSynced() const { return m_lastSynced; }
    QString problem() const { return m_problem; }

    // The folder the vault lives in, which the provider looks up in the sync
    // tool's own configuration.
    virtual void setFolder(const QString &path) = 0;

    // The file name a conflict copy stands in for, or an empty string when
    // the name is not a conflict copy. Names only: no path, no disk access.
    virtual QString conflictOriginal(const QString &fileName) const = 0;

signals:
    void statusChanged();

protected:
    void setStatus(const QString &state, const QStringList &devices, const QStringList &online,
                   const QString &problem = {});

    QString m_state = QStringLiteral("off");
    QStringList m_devices;
    QStringList m_devicesOnline;
    QDateTime m_lastSynced;
    QString m_problem;
};

// Alibi on a machine with no sync at all: nothing is ever a conflict copy.
class NoSyncProvider : public SyncProvider {
    Q_OBJECT

public:
    using SyncProvider::SyncProvider;
    void setFolder(const QString &) override {}
    QString conflictOriginal(const QString &) const override { return {}; }
};

// Syncthing, through the REST API of the instance running on this machine.
// It asks for the folder's state once, then waits on Syncthing's event
// stream (a long poll the server answers when something happens), so it
// does no work while nothing changes.
class SyncthingProvider : public SyncProvider {
    Q_OBJECT

public:
    // Tests pass their own config.xml; otherwise Syncthing's usual places.
    explicit SyncthingProvider(QObject *parent = nullptr, const QString &configPath = {});

    void setFolder(const QString &path) override;
    // Syncthing keeps both sides of a conflict: the winner under the real
    // name, the other as "<name>.sync-conflict-<date>-<time>-<device>.<ext>".
    QString conflictOriginal(const QString &fileName) const override;

    struct Config {
        QString address;   // http://127.0.0.1:8384
        QString apiKey;
        QString folderId;  // empty when no folder has this path
        QStringList folderDevices;
        QHash<QString, QString> deviceNames;
    };
    static Config readConfig(const QString &configPath, const QString &folderPath);
    static QString defaultConfigPath();

private:
    void connectToSyncthing();
    void refresh();
    void listen();
    void retryLater();
    QNetworkReply *get(const QString &path, int timeoutMs);

    QString m_configPath;
    QString m_folder;
    Config m_config;
    QString m_myId;
    QNetworkAccessManager m_network;
    QPointer<QNetworkReply> m_events;
    qint64 m_lastEvent = 0;
    QTimer m_refreshTimer;
    QTimer m_retryTimer;
    int m_retryDelay = 2000;
    int m_generation = 0;
};
