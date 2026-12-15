#pragma once

#include <QAbstractListModel>
#include <QList>
#include <QString>
#include <QStringList>

// The notes open as tabs, in order, and which one is in front. The editor
// shows one note at a time and switches between them, so a tab only has to
// remember where the writer was: the caret and how far the page was scrolled.
// The tabs come back on the next start.
class TabList : public QAbstractListModel {
    Q_OBJECT
    Q_PROPERTY(int current READ current WRITE setCurrent NOTIFY currentChanged)
    Q_PROPERTY(QString currentPath READ currentPath NOTIFY currentChanged)
    Q_PROPERTY(int count READ count NOTIFY countChanged)
    Q_PROPERTY(bool canReopen READ canReopen NOTIFY closedChanged)
    // Every tab's note, in order; changes whenever a tab opens, closes, moves
    // or follows a rename.
    Q_PROPERTY(QStringList paths READ paths NOTIFY pathsChanged)

public:
    enum Role { PathRole = Qt::UserRole + 1, TitleRole };

    explicit TabList(QObject *parent = nullptr);

    int current() const { return m_current; }
    void setCurrent(int index);
    QString currentPath() const;
    int count() const { return int(m_tabs.size()); }
    bool canReopen() const { return !m_closed.isEmpty(); }
    QStringList paths() const;

    int rowCount(const QModelIndex &parent = {}) const override;
    QVariant data(const QModelIndex &index, int role) const override;
    QHash<int, QByteArray> roleNames() const override;

    Q_INVOKABLE int indexOf(const QString &path) const;
    Q_INVOKABLE QString pathAt(int index) const;
    // Opens a note in a new tab after `after` (the end when out of range) and
    // returns its index; a note that is already open keeps its one tab.
    Q_INVOKABLE int add(const QString &path, int after = -1);
    // Puts another note in a tab, as following a link or picking from the
    // list does in Obsidian.
    Q_INVOKABLE void replace(int index, const QString &path);
    // Closes a tab. When it was in front, the one to its right (or left)
    // takes its place.
    Q_INVOKABLE void remove(int index);
    // Moves a tab to another place in the row, as dragging it does; the tab
    // in front stays in front wherever it goes.
    Q_INVOKABLE void move(int from, int to);
    // The most recently closed note, which is also forgotten as closed.
    Q_INVOKABLE QString takeClosed();
    Q_INVOKABLE void remember(int index, int cursor, qreal scroll);
    Q_INVOKABLE int cursorAt(int index) const;
    Q_INVOKABLE qreal scrollAt(int index) const;
    // A note or folder was renamed or moved: its tabs follow it.
    Q_INVOKABLE void renamed(const QString &oldPath, const QString &newPath);
    // A note or folder is gone: its tabs close.
    Q_INVOKABLE void removedPath(const QString &path);

    // From and to the settings; notes that no longer exist are left out.
    void load();
    void save() const;

signals:
    void currentChanged();
    void countChanged();
    void closedChanged();
    void pathsChanged();

private:
    struct Tab {
        QString path;
        int cursor = -1;
        qreal scroll = -1;
    };
    static bool within(const QString &path, const QString &folderOrFile);
    static QString title(const QString &path);

    QList<Tab> m_tabs;
    int m_current = -1;
    QStringList m_closed;
};
