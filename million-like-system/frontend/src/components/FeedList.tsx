import { Heart } from 'lucide-react';
import { FeedItem } from '../api/likeApi';

interface FeedListProps {
  items: FeedItem[];
  loading: boolean;
  onToggleLike: (item: FeedItem) => void;
}

function formatCount(n: number): string {
  return n.toLocaleString('zh-CN');
}

export function FeedList({ items, loading, onToggleLike }: FeedListProps) {
  if (loading && items.length === 0) {
    return (
      <div className="feed-list">
        {[1, 2, 3].map((k) => (
          <div key={k} className="card feed-card" style={{ opacity: 0.6 }}>
            <div style={{ height: 18, width: '30%', background: 'var(--bg-subtle)', borderRadius: 6, marginBottom: 12 }} />
            <div style={{ height: 22, width: '75%', background: 'var(--bg-subtle)', borderRadius: 6, marginBottom: 10 }} />
            <div style={{ height: 40, width: '100%', background: 'var(--bg-subtle)', borderRadius: 6 }} />
          </div>
        ))}
      </div>
    );
  }

  if (items.length === 0) {
    return (
      <div className="card feed-card" style={{ textAlign: 'center', color: 'var(--text-muted)' }}>
        暂无内容数据，请确认 Spring Boot 后端服务已启动。
      </div>
    );
  }

  return (
    <div className="feed-list">
      {items.map((item) => {
        const diff = item.likeCount - item.persistedCount;
        const isSynced = diff === 0;
        return (
          <article key={item.id} className="card feed-card">
            <div className="feed-meta">
              <span className="tag-pill">{item.tag}</span>
              <span className="author-text">
                {item.author} · #{item.id}
              </span>
            </div>

            <h2 className="feed-title">{item.title}</h2>
            <p className="feed-summary">{item.summary}</p>

            <div className="feed-footer">
              <button
                type="button"
                className={`like-btn ${item.liked ? 'liked' : ''}`}
                onClick={() => onToggleLike(item)}
                aria-pressed={item.liked}
              >
                <Heart
                  size={16}
                  fill={item.liked ? 'currentColor' : 'none'}
                  strokeWidth={2}
                />
                <span className="tabular">{formatCount(item.likeCount)}</span>
              </button>

              <div className="sync-meta tabular">
                <span>DB 已落库 {formatCount(item.persistedCount)}</span>
                <span>
                  <span className={`status-dot ${isSynced ? 'synced' : 'pending'}`} />
                  {isSynced ? '缓存与 DB 一致' : `待刷盘差值 ${diff > 0 ? `+${diff}` : diff}`}
                </span>
              </div>
            </div>
          </article>
        );
      })}
    </div>
  );
}
