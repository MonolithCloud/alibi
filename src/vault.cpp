#include "vault.h"

#include <QCollator>
#include <QDirIterator>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QRegularExpression>
#include <QSaveFile>
#include <QSettings>
#include <QStandardPaths>

#include <algorithm>

#include "outline.h"
#include "syncprovider.h"

namespace {

const QString expandedSetting = QStringLiteral("vault/expanded");
// Alibi's own folder inside the vault, for backups and the trash.
const QString internalName = QStringLiteral(".alibi");

QString stamp() {
    return QDateTime::currentDateTime().toString(QStringLiteral("yyyy-MM-dd HHmmss"));
}

} // namespace

bool Vault::Entry::operator==(const Entry &other) const {
    return name == other.name && path == other.path && folder == other.folder && depth == other.depth
        && expanded == other.expanded && conflictOf == other.conflictOf && conflicts == other.conflicts
        && modified == other.modified;
}

Vault::Vault(SyncProvider *sync, QObject *parent) : QAbstractListModel(parent), m_sync(sync) {
    const QStringList expanded = QSettings().value(expandedSetting).toStringList();
    m_expanded = QSet<QString>(expanded.begin(), expanded.end());

    // A sync or a save touches a folder several times in a row; look once
    // the burst has settled.
    m_rescanTimer.setSingleShot(true);
    m_rescanTimer.setInterval(150);
    connect(&m_rescanTimer, &QTimer::timeout, this, &Vault::rescan);
    connect(&m_watcher, &QFileSystemWatcher::directoryChanged, &m_rescanTimer, qOverload<>(&QTimer::start));
}

QString Vault::defaultPath() {
    return QDir(QStandardPaths::writableLocation(QStandardPaths::DocumentsLocation)).filePath(QStringLiteral("Alibi"));
}

bool Vault::isNoteName(const QString &fileName) {
    const QString suffix = QFileInfo(fileName).suffix().toLower();
    return !fileName.startsWith(QLatin1Char('.'))
        && (suffix == QStringLiteral("md") || suffix == QStringLiteral("markdown") || suffix == QStringLiteral("txt"));
}

void Vault::setPath(const QString &path) {
    const QString cleaned = QDir::cleanPath(QDir(path).absolutePath());
    if (cleaned != m_path) {
        m_path = cleaned;
        emit pathChanged();
    }
    rescan();
}

void Vault::setProblem(const QString &problem) {
    if (problem == m_problem)
        return;
    m_problem = problem;
    emit problemChanged();
}

void Vault::rescan() {
    QList<Entry> entries;
    QStringList folders;
    const QFileInfo root(m_path);
    if (!root.exists())
        setProblem(QStringLiteral("missing"));
    else if (!root.isDir())
        setProblem(QStringLiteral("notFolder"));
    else if (!root.isWritable())
        setProblem(QStringLiteral("notWritable"));
    else
        setProblem(QString());

    if (root.isDir()) {
        folders << m_path;
        scanFolder(m_path, 0, entries, folders);
    }
    watch(folders);
    updateLinkKeys();

    if (entries == m_entries)
        return;
    // Rows only change when the tree does, so a ListView keeps its place
    // through the many rescans that change nothing it shows.
    beginResetModel();
    m_entries = entries;
    endResetModel();
    ++m_revision;
    emit revisionChanged();
}

void Vault::scanFolder(const QString &folder, int depth, QList<Entry> &into, QStringList &folders) const {
    const QFileInfoList children = QDir(folder).entryInfoList(QDir::Dirs | QDir::Files | QDir::NoDotAndDotDot);
    QCollator collator;
    collator.setNumericMode(true);
    collator.setCaseSensitivity(Qt::CaseInsensitive);

    QList<QFileInfo> subfolders, notes;
    // Conflict copies, by the name of the note they belong to.
    QHash<QString, QList<QFileInfo>> conflicts;
    for (const QFileInfo &info : children) {
        // Hidden entries belong to tools: .alibi, .stfolder, .stversions, .git.
        if (info.fileName().startsWith(QLatin1Char('.')))
            continue;
        if (info.isDir()) {
            subfolders << info;
            continue;
        }
        if (!isNoteName(info.fileName()))
            continue;
        const QString original = m_sync ? m_sync->conflictOriginal(info.fileName()) : QString();
        if (!original.isEmpty() && QFileInfo::exists(QDir(folder).filePath(original)))
            conflicts[original] << info;
        else
            notes << info;
    }
    const auto byName = [&collator](const QFileInfo &a, const QFileInfo &b) {
        return collator.compare(a.fileName(), b.fileName()) < 0;
    };
    std::sort(subfolders.begin(), subfolders.end(), byName);
    std::sort(notes.begin(), notes.end(), byName);

    for (const QFileInfo &info : subfolders) {
        Entry entry;
        entry.name = info.fileName();
        entry.path = info.absoluteFilePath();
        entry.folder = true;
        entry.depth = depth;
        entry.expanded = m_expanded.contains(relativePath(entry.path));
        entry.modified = info.lastModified();
        into << entry;
        // Every folder is watched, open or not, so a change inside a closed
        // one is there when it opens.
        folders << entry.path;
        QList<Entry> inside;
        scanFolder(entry.path, depth + 1, inside, folders);
        if (entry.expanded)
            into << inside;
    }
    for (const QFileInfo &info : notes) {
        Entry entry;
        entry.name = info.fileName();
        entry.path = info.absoluteFilePath();
        entry.depth = depth;
        entry.modified = info.lastModified();
        QList<QFileInfo> copies = conflicts.value(info.fileName());
        // Newest first, so the most recent disagreement is on top.
        std::sort(copies.begin(), copies.end(), [](const QFileInfo &a, const QFileInfo &b) {
            return a.lastModified() > b.lastModified();
        });
        entry.conflicts = int(copies.size());
        into << entry;
        for (const QFileInfo &copy : copies) {
            Entry conflict;
            conflict.name = copy.fileName();
            conflict.path = copy.absoluteFilePath();
            conflict.depth = depth + 1;
            conflict.conflictOf = info.fileName();
            conflict.modified = copy.lastModified();
            into << conflict;
        }
    }
}

void Vault::watch(const QStringList &folders) {
    QStringList wanted = folders;
    if (wanted.isEmpty()) {
        // Until the vault exists, watch the nearest folder that does, so
        // creating it (here or by a sync) brings the tree in.
        // QDir::cdUp() refuses to step into a folder that doesn't exist,
        // so walk the path by name.
        QString ancestor = m_path;
        while (!QFileInfo(ancestor).isDir() && ancestor != QFileInfo(ancestor).absolutePath())
            ancestor = QFileInfo(ancestor).absolutePath();
        if (QFileInfo(ancestor).isDir())
            wanted << ancestor;
    }
    const QStringList watched = m_watcher.directories();
    QStringList gone, added;
    for (const QString &folder : watched)
        if (!wanted.contains(folder))
            gone << folder;
    for (const QString &folder : wanted)
        if (!watched.contains(folder))
            added << folder;
    if (!gone.isEmpty())
        m_watcher.removePaths(gone);
    if (!added.isEmpty())
        m_watcher.addPaths(added);
}

int Vault::rowCount(const QModelIndex &parent) const {
    return parent.isValid() ? 0 : int(m_entries.size());
}

QVariant Vault::data(const QModelIndex &index, int role) const {
    if (!index.isValid() || index.row() >= m_entries.size())
        return {};
    const Entry &entry = m_entries.at(index.row());
    switch (role) {
    case Qt::DisplayRole:
    case NameRole:
        return entry.name;
    case PathRole:
        return entry.path;
    case FolderRole:
        return entry.folder;
    case DepthRole:
        return entry.depth;
    case ExpandedRole:
        return entry.expanded;
    case ConflictOfRole:
        return entry.conflictOf;
    case ConflictsRole:
        return entry.conflicts;
    case ModifiedRole:
        return entry.modified;
    }
    return {};
}

QHash<int, QByteArray> Vault::roleNames() const {
    return {{NameRole, "name"},         {PathRole, "path"},           {FolderRole, "folder"},
            {DepthRole, "depth"},       {ExpandedRole, "expanded"},   {ConflictOfRole, "conflictOf"},
            {ConflictsRole, "conflicts"}, {ModifiedRole, "modified"}};
}

QString Vault::relativePath(const QString &path) const {
    return QDir(m_path).relativeFilePath(path);
}

bool Vault::contains(const QString &path) const {
    if (m_path.isEmpty() || path.isEmpty())
        return false;
    const QString cleaned = QDir::cleanPath(QFileInfo(path).absoluteFilePath());
    return cleaned == m_path || cleaned.startsWith(m_path + QLatin1Char('/'));
}

int Vault::rowOf(const QString &path) const {
    for (int row = 0; row < m_entries.size(); ++row)
        if (m_entries.at(row).path == path)
            return row;
    return -1;
}

QVariantMap Vault::entryAt(int row) const {
    QVariantMap entry;
    if (row < 0 || row >= m_entries.size())
        return entry;
    const QHash<int, QByteArray> roles = roleNames();
    for (auto it = roles.begin(); it != roles.end(); ++it)
        entry.insert(QString::fromUtf8(it.value()), data(index(row), it.key()));
    return entry;
}

QString Vault::folderFor(const QString &path) const {
    if (!contains(path))
        return m_path;
    const QFileInfo info(path);
    return info.isDir() ? info.absoluteFilePath() : info.absolutePath();
}

void Vault::setExpanded(const QString &path, bool expanded) {
    const QString relative = relativePath(path);
    if (expanded == m_expanded.contains(relative))
        return;
    if (expanded)
        m_expanded.insert(relative);
    else
        m_expanded.remove(relative);
    QStringList stored(m_expanded.begin(), m_expanded.end());
    stored.sort();
    QSettings().setValue(expandedSetting, stored);
    rescan();
}

void Vault::reveal(const QString &path) {
    if (!contains(path))
        return;
    bool changed = false;
    for (QString folder = QFileInfo(path).absolutePath(); folder != m_path && contains(folder);
         folder = QFileInfo(folder).absolutePath()) {
        const QString relative = relativePath(folder);
        if (!m_expanded.contains(relative)) {
            m_expanded.insert(relative);
            changed = true;
        }
    }
    if (!changed)
        return;
    QStringList stored(m_expanded.begin(), m_expanded.end());
    stored.sort();
    QSettings().setValue(expandedSetting, stored);
    rescan();
}

void Vault::createFolderIfMissing() {
    if (!QDir().mkpath(m_path))
        emit failed(tr("Could not create the vault folder %1.").arg(m_path));
    rescan();
}

QString Vault::uniqueName(const QString &folder, const QString &base, const QString &extension) const {
    const QDir dir(folder);
    for (int n = 1;; ++n) {
        const QString name = (n == 1 ? base : QStringLiteral("%1 %2").arg(base).arg(n)) + extension;
        if (!dir.exists(name))
            return name;
    }
}

QString Vault::createNote(const QString &folder) {
    const QString target = contains(folder) && QFileInfo(folder).isDir() ? folder : m_path;
    const QString path = QDir(target).filePath(uniqueName(target, tr("Untitled"), QStringLiteral(".md")));
    QFile file(path);
    // NewOnly: a note that turned up meanwhile is never overwritten.
    if (!file.open(QIODevice::WriteOnly | QIODevice::NewOnly)) {
        emit failed(tr("Could not create a note in %1.").arg(QFileInfo(target).fileName()));
        return {};
    }
    file.close();
    if (target != m_path)
        setExpanded(target, true);
    rescan();
    return path;
}

QString Vault::newNotePath(const QString &folder) {
    const QString target = contains(folder) && QFileInfo(folder).isDir() ? folder : m_path;
    // Open, so the note is in view once it is written.
    if (target != m_path)
        setExpanded(target, true);
    return QDir(target).filePath(uniqueName(target, tr("Untitled"), QStringLiteral(".md")));
}

bool Vault::exists(const QString &path) const {
    return !path.isEmpty() && QFileInfo::exists(path);
}

QString Vault::createFolder(const QString &parentFolder) {
    const QString target = contains(parentFolder) && QFileInfo(parentFolder).isDir() ? parentFolder : m_path;
    const QString path = QDir(target).filePath(uniqueName(target, tr("New folder"), QString()));
    if (!QDir().mkdir(path)) {
        emit failed(tr("Could not create a folder in %1.").arg(QFileInfo(target).fileName()));
        return {};
    }
    if (target != m_path)
        setExpanded(target, true);
    rescan();
    return path;
}

QString Vault::renameTarget(const QString &path, const QString &newName) const {
    const QFileInfo info(path);
    QString name = newName.trimmed();
    static const QRegularExpression forbidden(QStringLiteral("[/\\x00-\\x1f\\x7f]"));
    if (name.isEmpty() || name == QStringLiteral(".") || name == QStringLiteral("..") || name.contains(forbidden)
        || name.startsWith(QLatin1Char('.')))
        return {};
    // A note keeps its kind: a name typed without an extension takes the old one.
    if (!info.isDir() && !isNoteName(name))
        name += QLatin1Char('.') + info.suffix();
    return info.dir().filePath(name);
}

QString Vault::rename(const QString &path, const QString &newName) {
    const QFileInfo info(path);
    const QString target = renameTarget(path, newName);
    if (target.isEmpty()) {
        emit failed(tr("\"%1\" can't be used as a name.").arg(newName.trimmed()));
        return {};
    }
    const QString name = QFileInfo(target).fileName();
    if (name == info.fileName())
        return path;
    // A name that differs only in case is the same file on some filesystems,
    // and the phone may be one of them.
    if (QFileInfo::exists(target) && name.compare(info.fileName(), Qt::CaseInsensitive) != 0) {
        emit failed(tr("%1 already exists.").arg(name));
        return {};
    }
    if (!QDir().rename(path, target)) {
        emit failed(tr("Could not rename %1.").arg(info.fileName()));
        return {};
    }
    if (info.isDir() && m_expanded.contains(relativePath(path))) {
        m_expanded.remove(relativePath(path));
        setExpanded(target, true);
    }
    rescan();
    return target;
}

bool Vault::isTextFile(const QString &path) {
    const QFileInfo info(path);
    constexpr qint64 largest = 20 * 1024 * 1024;
    if (!info.isFile() || info.size() > largest)
        return false;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return false;
    return !file.read(8192).contains('\0');
}

QString Vault::importFile(const QString &path, const QString &folder) {
    const QFileInfo info(path);
    if (!info.isFile()) {
        emit failed(tr("Could not find %1.").arg(info.fileName()));
        return {};
    }
    const QString target = contains(folder) && QFileInfo(folder).isDir() ? folder : m_path;
    const QString suffix = info.suffix().isEmpty() ? QString() : QLatin1Char('.') + info.suffix();
    const QString copy = QDir(target).filePath(uniqueName(target, info.completeBaseName(), suffix));
    if (!QFile::copy(path, copy)) {
        emit failed(tr("Could not copy %1 into the vault.").arg(info.fileName()));
        return {};
    }
    // The copy is the vault's own: writable even when the original was not.
    QFile::setPermissions(copy, QFile::permissions(copy) | QFileDevice::WriteOwner | QFileDevice::ReadOwner);
    if (target != m_path)
        setExpanded(target, true);
    rescan();
    return copy;
}

QString Vault::move(const QString &path, const QString &folder) {
    const QFileInfo info(path);
    const QString source = QDir::cleanPath(info.absoluteFilePath());
    const QString destination = QDir::cleanPath(folder.isEmpty() ? m_path : QFileInfo(folder).absoluteFilePath());
    if (!contains(source) || source == m_path || !info.exists()) {
        emit failed(tr("Only notes and folders inside the vault can be moved."));
        return {};
    }
    if (!contains(destination) || !QFileInfo(destination).isDir()) {
        emit failed(tr("%1 isn't a folder in the vault.").arg(QFileInfo(destination).fileName()));
        return {};
    }
    if (QDir::cleanPath(info.absolutePath()) == destination)
        return source;
    if (info.isDir() && (destination == source || destination.startsWith(source + QLatin1Char('/')))) {
        emit failed(tr("A folder can't go inside itself."));
        return {};
    }
    const QString target = QDir(destination).filePath(info.fileName());
    if (QFileInfo::exists(target)) {
        emit failed(tr("%1 already exists in %2.").arg(info.fileName(),
                    destination == m_path ? QFileInfo(m_path).fileName() : QFileInfo(destination).fileName()));
        return {};
    }

    // A note's conflict copies sit beside it under its name, so they only
    // stay its copies if they move along.
    QStringList copies;
    if (!info.isDir() && m_sync) {
        const QStringList siblings = info.dir().entryList(QDir::Files | QDir::NoDotAndDotDot);
        for (const QString &name : siblings)
            if (m_sync->conflictOriginal(name) == info.fileName())
                copies << name;
    }

    const QString oldRelative = relativePath(source);
    if (!QDir().rename(source, target)) {
        emit failed(tr("Could not move %1.").arg(info.fileName()));
        return {};
    }
    for (const QString &name : std::as_const(copies)) {
        const QString copyTarget = QDir(destination).filePath(name);
        if (!QFileInfo::exists(copyTarget))
            QDir().rename(info.dir().filePath(name), copyTarget);
    }

    // A moved folder, and the folders inside it, stay as open as they were.
    if (info.isDir()) {
        const QString newRelative = relativePath(target);
        QSet<QString> expanded;
        for (const QString &entry : std::as_const(m_expanded)) {
            if (entry == oldRelative)
                expanded.insert(newRelative);
            else if (entry.startsWith(oldRelative + QLatin1Char('/')))
                expanded.insert(newRelative + entry.mid(oldRelative.size()));
            else
                expanded.insert(entry);
        }
        m_expanded = expanded;
        QStringList stored(m_expanded.begin(), m_expanded.end());
        stored.sort();
        QSettings().setValue(expandedSetting, stored);
    }
    // The folder it went into opens, so the moved row is there to see.
    if (destination != m_path)
        setExpanded(destination, true);
    rescan();
    return target;
}

QString Vault::internalFolder(const QString &kind) const {
    return QDir(m_path).filePath(internalName + QLatin1Char('/') + kind);
}

bool Vault::moveToTrash(const QString &path) {
    if (!contains(path) || path == m_path) {
        emit failed(tr("Only notes and folders inside the vault can be removed."));
        return false;
    }
    // The trash keeps each removal in its own folder, with the note's place
    // in the vault, so putting it back is a matter of moving it.
    const QString target = QDir(internalFolder(QStringLiteral("trash")) + QLatin1Char('/') + stamp())
                               .filePath(relativePath(path));
    if (!QDir().mkpath(QFileInfo(target).absolutePath()) || !QDir().rename(path, target)) {
        emit failed(tr("Could not remove %1.").arg(QFileInfo(path).fileName()));
        return false;
    }
    rescan();
    return true;
}

void Vault::backup(const QString &filePath, const QString &text, const QString &reason) {
    const QFileInfo info(filePath);
    // Notes from outside the vault keep their backups with Alibi's own data.
    const QString folder = contains(filePath)
        ? QDir(internalFolder(QStringLiteral("backups"))).filePath(QFileInfo(relativePath(filePath)).path())
        : QDir(QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)).filePath(QStringLiteral("backups"));
    const QString name = QStringLiteral("%1 %2 %3.%4")
                             .arg(info.completeBaseName(), stamp(), reason,
                                  info.suffix().isEmpty() ? QStringLiteral("md") : info.suffix());
    QDir().mkpath(folder);
    QSaveFile file(QDir(folder).filePath(name));
    if (!file.open(QIODevice::WriteOnly) || file.write(text.toUtf8()) < 0 || !file.commit())
        emit failed(tr("Could not keep a backup of %1.").arg(info.fileName()));
}

void Vault::sharePalette(const QString &colorsToml, int rounding) {
    if (m_path.isEmpty() || !QFileInfo(m_path).isDir())
        return;
    QFile source(colorsToml);
    if (!source.open(QIODevice::ReadOnly))
        return;
    QByteArray palette = source.readAll();
    if (!palette.endsWith('\n'))
        palette += '\n';
    palette += "\n# Shared by Alibi: the desktop's window rounding, for the phone's corners.\nalibi_rounding = "
        + QByteArray::number(rounding) + "\n";
    const QString target = QDir(m_path).filePath(QStringLiteral(".alibi-theme.toml"));
    QFile current(target);
    if (current.open(QIODevice::ReadOnly) && current.readAll() == palette)
        return;
    current.close();
    QSaveFile file(target);
    if (!file.open(QIODevice::WriteOnly) || file.write(palette) < 0 || !file.commit())
        emit failed(tr("Could not share the theme with your other devices."));
}

namespace {

// A link's name as a note's file would have it: without the extension
// Obsidian leaves off, with "/" between folders and no stray slashes.
QString linkName(const QString &target) {
    QString name = QDir::cleanPath(target.trimmed());
    while (name.startsWith(QLatin1Char('/')))
        name.remove(0, 1);
    return name;
}

} // namespace

QString Vault::resolveLink(const QString &target, const QString &fromPath) const {
    const QString name = linkName(target);
    if (m_path.isEmpty() || name.isEmpty() || name == QStringLiteral("."))
        return {};
    const bool hasExtension = isNoteName(QFileInfo(name).fileName());
    const QString fromFolder = QFileInfo(fromPath).absolutePath();

    QString best;
    int bestRank = 0;
    QDirIterator it(m_path, QDir::Files, QDirIterator::Subdirectories);
    while (it.hasNext()) {
        const QString path = it.next();
        const QString relative = path.mid(m_path.length() + 1);
        if (relative.startsWith(QLatin1Char('.')) || relative.contains(QStringLiteral("/."))
                || !isNoteName(it.fileName()))
            continue;
        const QString key = hasExtension ? relative
            : relative.left(relative.length() - QFileInfo(relative).suffix().length() - 1);
        if (key.compare(name, Qt::CaseInsensitive) != 0
                && !key.endsWith(QLatin1Char('/') + name, Qt::CaseInsensitive))
            continue;
        // Beside the linking note first, then fewest folders down; an exact
        // case and a .md file win a tie.
        const int rank = (QFileInfo(path).absolutePath() == fromFolder ? 0 : 1000)
            + int(relative.count(QLatin1Char('/'))) * 10
            + (key.endsWith(name) ? 0 : 2)
            + (QFileInfo(path).suffix().compare(QStringLiteral("md"), Qt::CaseInsensitive) == 0 ? 0 : 1);
        if (best.isEmpty() || rank < bestRank || (rank == bestRank && path < best)) {
            best = path;
            bestRank = rank;
        }
    }
    return best;
}

QVariantList Vault::linkTargets() const {
    struct Target { QString name, folder, key; };
    QList<Target> targets;
    QHash<QString, int> names;
    if (m_path.isEmpty())
        return {};
    QDirIterator it(m_path, QDir::Files, QDirIterator::Subdirectories);
    while (it.hasNext()) {
        const QString path = it.next();
        const QString relative = path.mid(m_path.length() + 1);
        if (relative.startsWith(QLatin1Char('.')) || relative.contains(QStringLiteral("/."))
                || !isNoteName(it.fileName()))
            continue;
        const QFileInfo info(relative);
        const QString folder = info.path() == QStringLiteral(".") ? QString() : info.path();
        targets.append({info.completeBaseName(), folder, relative.left(relative.length() - info.suffix().length() - 1)});
        ++names[info.completeBaseName().toLower()];
    }
    QCollator collator;
    collator.setNumericMode(true);
    collator.setCaseSensitivity(Qt::CaseInsensitive);
    std::sort(targets.begin(), targets.end(), [&](const Target &a, const Target &b) {
        const int byName = collator.compare(a.name, b.name);
        return byName != 0 ? byName < 0 : collator.compare(a.folder, b.folder) < 0;
    });
    QVariantList list;
    for (const Target &target : targets)
        list.append(QVariantMap{
            {QStringLiteral("name"), target.name},
            {QStringLiteral("folder"), target.folder},
            {QStringLiteral("insert"), names.value(target.name.toLower()) > 1 ? target.key : target.name}});
    return list;
}

void Vault::updateLinkKeys() {
    QStringList keys, withExtension;
    if (!m_path.isEmpty() && m_problem.isEmpty()) {
        QDirIterator it(m_path, QDir::Files, QDirIterator::Subdirectories);
        while (it.hasNext()) {
            const QString path = it.next();
            const QString relative = path.mid(m_path.length() + 1).toLower();
            if (relative.startsWith(QLatin1Char('.')) || relative.contains(QStringLiteral("/."))
                    || !isNoteName(it.fileName()))
                continue;
            withExtension << relative;
            keys << relative.left(relative.length() - QFileInfo(relative).suffix().length() - 1);
        }
    }
    keys.sort();
    withExtension.sort();
    if (keys == m_linkKeys && withExtension == m_linkKeysWithExtension)
        return;
    m_linkKeys = keys;
    m_linkKeysWithExtension = withExtension;
    emit linkTargetsChanged();
}

bool Vault::hasLinkTarget(const QString &target) const {
    const int hash = int(target.indexOf(QLatin1Char('#')));
    const QString name = linkName(hash < 0 ? target : target.left(hash)).toLower();
    if (name.isEmpty() || name == QStringLiteral("."))
        return true;
    const QStringList &keys = isNoteName(QFileInfo(name).fileName()) ? m_linkKeysWithExtension : m_linkKeys;
    const QString tail = QLatin1Char('/') + name;
    return std::any_of(keys.cbegin(), keys.cend(), [&](const QString &key) {
        return key == name || key.endsWith(tail);
    });
}

QVariantList Vault::headingsOf(const QString &path) const {
    if (path.isEmpty() || !isTextFile(path))
        return {};
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return {};
    return Outline::headings(QString::fromUtf8(file.readAll()));
}

QString Vault::createLinkedNote(const QString &target) {
    const QString name = linkName(target);
    if (m_path.isEmpty() || name.isEmpty() || name.startsWith(QLatin1Char('.'))
            || name.contains(QStringLiteral("/.")) || name.contains(QLatin1Char('\\'))) {
        emit failed(tr("A note can't be named %1.").arg(target.trimmed()));
        return {};
    }
    const QString fileName = isNoteName(QFileInfo(name).fileName()) ? name : name + QStringLiteral(".md");
    const QString path = QDir(m_path).filePath(fileName);
    const QString folder = QFileInfo(path).absolutePath();
    if (!contains(path) || !QDir().mkpath(folder)) {
        emit failed(tr("Could not create the note %1.").arg(name));
        return {};
    }
    QFile file(path);
    // NewOnly: a note that turned up meanwhile is never overwritten.
    if (!QFileInfo::exists(path) && !file.open(QIODevice::WriteOnly | QIODevice::NewOnly)) {
        emit failed(tr("Could not create the note %1.").arg(name));
        return {};
    }
    file.close();
    for (QString open = folder; open != m_path && contains(open); open = QFileInfo(open).absolutePath())
        setExpanded(open, true);
    rescan();
    return path;
}
