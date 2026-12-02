import { Activity, Flame, RefreshCw } from 'lucide-react';

interface HeaderBarProps {
  userId: string;
  onUserChange: (uid: string) => void;
  onOpenStressTest: () => void;
  onRefresh: () => void;
  refreshing: boolean;
}

const DEMO_USERS = [
  { id: 'user_1001', label: '林深 (user_1001)' },
  { id: 'user_1002', label: '苏晚 (user_1002)' },
  { id: 'user_1003', label: '陈默 (user_1003)' },
  { id: 'user_9999', label: '压测观测员 (user_9999)' },
];

export function HeaderBar({
  userId,
  onUserChange,
  onOpenStressTest,
  onRefresh,
  refreshing,
}: HeaderBarProps) {
  return (
    <header className="topbar">
      <div className="topbar-inner">
        <div className="brand">
          <div className="brand-mark" aria-hidden="true">
            <Flame size={18} />
          </div>
          <div>
            <h1 className="brand-title">PulseLike</h1>
            <p className="brand-sub">百万级高并发点赞系统 · Spring Boot + React</p>
          </div>
        </div>

        <div className="topbar-controls">
          <label className="user-select-wrap">
            <span>当前身份</span>
            <select
              className="select-input"
              value={userId}
              onChange={(e) => onUserChange(e.target.value)}
            >
              {DEMO_USERS.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.label}
                </option>
              ))}
            </select>
          </label>

          <button
            type="button"
            className="btn btn-secondary"
            onClick={onRefresh}
            disabled={refreshing}
          >
            <RefreshCw size={15} />
            刷新状态
          </button>

          <button type="button" className="btn btn-primary" onClick={onOpenStressTest}>
            <Activity size={15} />
            高并发压测
          </button>
        </div>
      </div>
    </header>
  );
}
