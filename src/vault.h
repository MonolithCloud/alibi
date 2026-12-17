#pragma once

#include <QAbstractListModel>
#include <QDateTime>
#include <QFileSystemWatcher>
#include <QList>
#include <QSet>
#include <QString>
#include <QTimer>
#include <QUrl>
#include <QVariantMap>

class SyncProvider;

// The folder every note lives in, shown as a tree flattened into rows (a
// folder's rows follow it while it is expanded), so a plain ListView can show
// it and walk it from the keyboard. It follows the disk on its own: anything
// another app or a sync tool changes shows up without asking.
//
// Nothing in the vault is ever deleted outright. Removing a note moves it to
// .alibi/trash, and text Alibi is about to throw away (unsaved edits on a
// reload, a version about to be overwritten) is copied to .alibi/backups
// first. .alibi is left out of sync and kept per device.
class Vault : public QAbstractListModel {
    Q_OBJECT
    Q_PROPERTY(QString path READ path NOTIFY pathChanged)
    // Empty while the vault is usable, otherwise "missing", "notFolder" or
    // "notWritable", which the window turns into words.
    Q_PROPERTY(QString problem READ problem NOTIFY problemChanged)
    // Goes up whenever the rows change, so a binding over entryAt() redoes itself.
    Q_PROPERTY(int revision READ revision NOTIFY revisionChanged)

public:
    enum Role {
        NameRole = Qt::UserRole + 1,
        PathRole,
        FolderRole,
        DepthRole,
        ExpandedRole,
        // The file name of the note a conflict copy belongs to, or empty.
        ConflictOfRole,
        // How many conflict copies a note has waiting.
        ConflictsRole,
        ModifiedRole,
    };

    struct Entry {
        QString name;
        QString path;
        bool folder = false;
        int depth = 0;
        bool expanded = false;
        QString conflictOf;
        int conflicts = 0;
        QDateTime modified;
        bool operator==(const Entry &other) const;
    };

    explicit Vault(SyncProvider *sync, QObject *parent = nullptr);

    QString path() const { return m_path; }
    QString problem() const { return m_problem; }
    int revision() const { return m_revision; }
    void setPath(const QString &path);

    // The folder Alibi uses when none has been chosen.
    static QString defaultPath();
    static bool isNoteName(const QString &fileName);

    int rowCount(const QModelIndex &parent = {}) const override;
    QVariant data(const QModelIndex &index, int role) const override;
    QHash<int, QByteArray> roleNames() const override;
    const QList<Entry> &entries() const { return m_entries; }

    Q_INVOKABLE bool contains(const QString &path) const;
    Q_INVOKABLE int rowOf(const QString &path) const;
    // A row's roles by name, or an empty map past the end.
    Q_INVOKABLE QVariantMap entryAt(int row) const;
    // The folder a new note goes into when this row is selected: the row
    // itself for a folder, the note's own folder otherwise.
    Q_INVOKABLE QString folderFor(const QString &path) const;
    Q_INVOKABLE void setExpanded(const QString &path, bool expanded);
    // Opens every folder above a note, so its row is there to select.
    Q_INVOKABLE void reveal(const QString &path);
    Q_INVOKABLE void createFolderIfMissing();
    // Between the window's paths and the editor's URLs, which QML can't
    // convert safely itself: a '#' or '?' in a name would end the path.
    Q_INVOKABLE static QUrl urlFor(const QString &path) { return QUrl::fromLocalFile(path); }
    Q_INVOKABLE static QString pathFor(const QUrl &url) { return url.isLocalFile() ? url.toLocalFile() : QString(); }

    // Each returns the new path, or an empty string after reporting failed().
    Q_INVOKABLE QString createNote(const QString &folder);
    // Alibi: where a new note in this folder would go, under a name no file
    // has, without creating it: the note is written once something is in it.
    Q_INVOKABLE QString newNotePath(const QString &folder);
    Q_INVOKABLE bool exists(const QString &path) const;
    Q_INVOKABLE QString createFolder(const QString &parentFolder);
    // Where renaming a note or folder to newName would take it, as rename()
    // works it out (a note keeps its kind), or "" when the name can't be used.
    // Works for a draft not written yet too.
    Q_INVOKABLE QString renameTarget(const QString &path, const QString &newName) const;
    Q_INVOKABLE QString rename(const QString &path, const QString &newName);
    // Copies a file from outside the vault into a folder of it (the top when
    // "" or not in the vault), under its own name or the next free one, and
    // returns the copy's path ("" when it could not be copied).
    Q_INVOKABLE QString importFile(const QString &path, const QString &folder);
    // The note a [[wiki link]] names ("Note", "Folder/Note", "Note.md"), as
    // Obsidian finds it: by name anywhere in the vault, the one beside the
    // linking note first, then the one nearest the top. "" when none has it.
    Q_INVOKABLE QString resolveLink(const QString &target, const QString &fromPath) const;
    // Every note a [[wiki link]] can name, for completing one as it's typed:
    // name (the file's name without its extension), folder (relative to the
    // vault, "" at the top) and insert (what to write between the brackets:
    // the name, or the folder and name when another note has the same name),
    // sorted by name.
    Q_INVOKABLE QVariantList linkTargets() const;
    // Whether a [[wiki link]]'s target ("Note", "Folder/Note#Heading") names
    // a note in the vault, as resolveLink would find it; quick, from a list
    // kept with each look at the disk. An empty name (a heading of the same
    // note) is always there.
    Q_INVOKABLE bool hasLinkTarget(const QString &target) const;
    // The headings of a note in the vault, as the outline lists them.
    Q_INVOKABLE QVariantList headingsOf(const QString &path) const;
    // Creates the note a link names that none has yet, at the vault's top or
    // in the folders it names, and returns its path ("" if it can't be).
    Q_INVOKABLE QString createLinkedNote(const QString &target);
    // Whether a file can be opened as a note: a file, not too big for the
    // editor, and text rather than an image or a document (no zero bytes in
    // its first few kilobytes, as tools like grep and git tell them apart).
    Q_INVOKABLE static bool isTextFile(const QString &path);
    // Moves a note or folder into another folder of the vault (the vault
    // itself for its top level), keeping its name; a note's conflict copies
    // go with it, and moved folders stay open. Nothing is overwritten.
    Q_INVOKABLE QString move(const QString &path, const QString &folder);
    Q_INVOKABLE bool moveToTrash(const QString &path);

public slots:
    // Keeps a copy of text that is about to be lost. The reason ends up in
    // the backup's name ("unsaved", "replaced").
    void backup(const QString &filePath, const QString &text, const QString &reason);
    // Copies the Omarchy palette (a colors.toml) into the vault as
    // .alibi-theme.toml, which Syncthing carries to the phone, so Alibi there
    // wears the desktop's theme, with the window rounding (alibi_rounding)
    // so its corners match. Writes only when it changed.
    void sharePalette(const QString &colorsToml, int rounding = 0);
    void rescan();

signals:
    void pathChanged();
    void problemChanged();
    void revisionChanged();
    // Notes came or went, so links to them may now find them or not.
    void linkTargetsChanged();
    void failed(const QString &message);

private:
    QString relativePath(const QString &path) const;
    QString uniqueName(const QString &folder, const QString &base, const QString &extension) const;
    QString internalFolder(const QString &kind) const;
    void scanFolder(const QString &folder, int depth, QList<Entry> &into, QStringList &folders) const;
    void watch(const QStringList &folders);
    void setProblem(const QString &problem);
    void updateLinkKeys();

    SyncProvider *m_sync;
    QString m_path;
    QString m_problem;
    QList<Entry> m_entries;
    // Every note's path in the vault, lower case, with and without its
    // extension, for hasLinkTarget.
    QStringList m_linkKeys;
    QStringList m_linkKeysWithExtension;
    int m_revision = 0;
    QSet<QString> m_expanded;
    QFileSystemWatcher m_watcher;
    QTimer m_rescanTimer;
};
