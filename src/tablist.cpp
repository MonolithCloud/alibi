#include "tablist.h"

#include <QFileInfo>
#include <QSettings>

namespace {
const QString openSetting = QStringLiteral("tabs/open");
const QString currentSetting = QStringLiteral("tabs/current");
// Enough to undo a run of closes, not a history.
constexpr int closedLimit = 20;
} // namespace

TabList::TabList(QObject *parent) : QAbstractListModel(parent) {
    connect(this, &QAbstractItemModel::rowsInserted, this, &TabList::pathsChanged);
    connect(this, &QAbstractItemModel::rowsRemoved, this, &TabList::pathsChanged);
    connect(this, &QAbstractItemModel::rowsMoved, this, &TabList::pathsChanged);
    connect(this, &QAbstractItemModel::dataChanged, this, &TabList::pathsChanged);
    connect(this, &QAbstractItemModel::modelReset, this, &TabList::pathsChanged);
}

void TabList::setCurrent(int index) {
    const int bounded = m_tabs.isEmpty() ? -1 : qBound(0, index, int(m_tabs.size()) - 1);
    if (bounded == m_current)
        return;
    m_current = bounded;
    save();
    emit currentChanged();
}

QString TabList::currentPath() const {
    return pathAt(m_current);
}

QStringList TabList::paths() const {
    QStringList out;
    for (const Tab &tab : m_tabs)
        out << tab.path;
    return out;
}

int TabList::rowCount(const QModelIndex &parent) const {
    return parent.isValid() ? 0 : int(m_tabs.size());
}

QVariant TabList::data(const QModelIndex &index, int role) const {
    if (!index.isValid() || index.row() >= m_tabs.size())
        return {};
    const Tab &tab = m_tabs.at(index.row());
    switch (role) {
    case PathRole:
        return tab.path;
    case Qt::DisplayRole:
    case TitleRole:
        return title(tab.path);
    }
    return {};
}

QHash<int, QByteArray> TabList::roleNames() const {
    return {{PathRole, "path"}, {TitleRole, "title"}};
}

QString TabList::title(const QString &path) {
    const QFileInfo info(path);
    // Notes go by their name alone, as in the sidebar; other files keep
    // their extension, which says what they are.
    return info.suffix().compare(QStringLiteral("md"), Qt::CaseInsensitive) == 0 ? info.completeBaseName()
                                                                               : info.fileName();
}

int TabList::indexOf(const QString &path) const {
    for (int i = 0; i < m_tabs.size(); ++i)
        if (m_tabs.at(i).path == path)
            return i;
    return -1;
}

QString TabList::pathAt(int index) const {
    return index >= 0 && index < m_tabs.size() ? m_tabs.at(index).path : QString();
}

int TabList::add(const QString &path, int after) {
    const int existing = indexOf(path);
    if (existing >= 0)
        return existing;
    const int at = after >= 0 && after < m_tabs.size() ? after + 1 : int(m_tabs.size());
    beginInsertRows({}, at, at);
    m_tabs.insert(at, Tab{path});
    endInsertRows();
    // The tab in front stays in front, wherever the new one went.
    if (m_current >= at) {
        ++m_current;
        emit currentChanged();
    }
    emit countChanged();
    save();
    return at;
}

void TabList::replace(int index, const QString &path) {
    if (index < 0 || index >= m_tabs.size() || m_tabs.at(index).path == path)
        return;
    const int elsewhere = indexOf(path);
    if (elsewhere >= 0) {
        // Already open: the note keeps that tab, and this one closes.
        remove(index);
        setCurrent(indexOf(path));
        return;
    }
    m_closed.removeAll(path);
    m_tabs[index] = Tab{path};
    emit dataChanged(this->index(index), this->index(index));
    if (index == m_current)
        emit currentChanged();
    save();
}

void TabList::remove(int index) {
    if (index < 0 || index >= m_tabs.size())
        return;
    m_closed.removeAll(m_tabs.at(index).path);
    m_closed.append(m_tabs.at(index).path);
    while (m_closed.size() > closedLimit)
        m_closed.removeFirst();
    beginRemoveRows({}, index, index);
    m_tabs.removeAt(index);
    endRemoveRows();
    const int before = m_current;
    if (m_tabs.isEmpty())
        m_current = -1;
    else if (index < m_current || (index == m_current && m_current == m_tabs.size()))
        --m_current;
    // A closed front tab hands over to its neighbour even when the index
    // stays the same, so the window loads that note either way.
    if (m_current != before || index == before)
        emit currentChanged();
    emit countChanged();
    emit closedChanged();
    save();
}

void TabList::move(int from, int to) {
    const int last = int(m_tabs.size()) - 1;
    if (from < 0 || from > last || to < 0 || to > last || from == to)
        return;
    // Qt counts the destination before the move: one past `to` going right.
    beginMoveRows({}, from, from, {}, to > from ? to + 1 : to);
    m_tabs.move(from, to);
    endMoveRows();
    const int before = m_current;
    if (m_current == from)
        m_current = to;
    else if (from < m_current && m_current <= to)
        --m_current;
    else if (to <= m_current && m_current < from)
        ++m_current;
    if (m_current != before)
        emit currentChanged();
    save();
}

QString TabList::takeClosed() {
    while (!m_closed.isEmpty()) {
        const QString path = m_closed.takeLast();
        if (QFileInfo::exists(path) && indexOf(path) < 0) {
            emit closedChanged();
            return path;
        }
    }
    emit closedChanged();
    return {};
}

void TabList::remember(int index, int cursor, qreal scroll) {
    if (index < 0 || index >= m_tabs.size())
        return;
    m_tabs[index].cursor = cursor;
    m_tabs[index].scroll = scroll;
}

int TabList::cursorAt(int index) const {
    return index >= 0 && index < m_tabs.size() ? m_tabs.at(index).cursor : -1;
}

qreal TabList::scrollAt(int index) const {
    return index >= 0 && index < m_tabs.size() ? m_tabs.at(index).scroll : -1;
}

bool TabList::within(const QString &path, const QString &folderOrFile) {
    return path == folderOrFile || path.startsWith(folderOrFile + QLatin1Char('/'));
}

void TabList::renamed(const QString &oldPath, const QString &newPath) {
    for (int i = 0; i < m_tabs.size(); ++i) {
        if (!within(m_tabs.at(i).path, oldPath))
            continue;
        m_tabs[i].path = newPath + m_tabs.at(i).path.mid(oldPath.size());
        emit dataChanged(index(i), index(i));
        if (i == m_current)
            emit currentChanged();
    }
    for (QString &closed : m_closed)
        if (within(closed, oldPath))
            closed = newPath + closed.mid(oldPath.size());
    save();
}

void TabList::removedPath(const QString &path) {
    for (int i = int(m_tabs.size()) - 1; i >= 0; --i)
        if (within(m_tabs.at(i).path, path))
            remove(i);
}

void TabList::load() {
    QSettings settings;
    QList<Tab> tabs;
    const QStringList stored = settings.value(openSetting).toStringList();
    const QString front = stored.value(settings.value(currentSetting, 0).toInt());
    int current = -1;
    for (const QString &path : stored) {
        if (!QFileInfo::exists(path))
            continue;
        if (path == front)
            current = int(tabs.size());
        tabs << Tab{path};
    }
    beginResetModel();
    m_tabs = tabs;
    m_current = tabs.isEmpty() ? -1 : qMax(0, current);
    endResetModel();
    emit countChanged();
    emit currentChanged();
}

void TabList::save() const {
    QSettings settings;
    settings.setValue(openSetting, paths());
    settings.setValue(currentSetting, m_current);
}
