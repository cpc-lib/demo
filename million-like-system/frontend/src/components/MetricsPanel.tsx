import { Database, Layers, Server } from 'lucide-react';
import { SystemMetrics } from '../api/likeApi';

interface MetricsPanelProps {
  metrics: SystemMetrics | null;
  clientCoalesced: number;
  onManualFlush: () => void;
  flushing: boolean;
}

function formatTime(iso: string): string {
  try {
    return new Date(iso).toLocaleTimeString('zh-CN', { hour12: false });
  } catch {
    return iso;
  }
}

export function MetricsPanel({
  metrics,
  clientCoalesced,
  onManualFlush,
  flushing,
}: MetricsPanelProps) {
  if (!metrics) {
    return (
      <aside className="card metrics-panel">
        <div style={{ color: 'var(--text-muted)' }}>正在连接监控指标接口...</div>
      </aside>
    );
  }

  return (
    <aside className="card metrics-panel">
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap' }}>
        <span className="engine-badge">
          <Server size={13} style={{ flexShrink: 0 }} />
          {metrics.engineMode}
        </span>
        <button
          type="button"
          className="btn btn-secondary"
          style={{ height: 30, padding: '0 10px', fontSize: 12 }}
          onClick={onManualFlush}
          disabled={flushing || metrics.pendingBufferSize === 0}
        >
          <Database size={13} />
          立即刷盘
        </button>
      </div>

      <div className="kpi-grid">
        <div className="kpi-box">
          <div className="kpi-label">L1 Caffeine 命中率</div>
          <div className="kpi-value tabular">{metrics.l1CacheHitRate.toFixed(1)}%</div>
        </div>
        <div className="kpi-box">
          <div className="kpi-label">DB 写削峰比</div>
          <div className="kpi-value accent tabular">{metrics.peakShavingRatio.toFixed(1)}%</div>
        </div>
        <div className="kpi-box">
          <div className="kpi-label">待落库缓冲水位</div>
          <div className="kpi-value tabular">{metrics.pendingBufferSize.toLocaleString()}</div>
        </div>
        <div className="kpi-box">
          <div className="kpi-label">累计写请求 / 批次</div>
          <div className="kpi-value tabular">
            {metrics.totalWriteRequests.toLocaleString()} / {metrics.totalFlushBatches}
          </div>
        </div>
      </div>

      <div
        style={{
          padding: '10px 12px',
          borderRadius: 8,
          background: 'var(--bg-page)',
          border: '1px solid var(--border-subtle)',
          fontSize: 12,
          color: 'var(--text-secondary)',
          display: 'flex',
          flexDirection: 'column',
          gap: 4,
        }}
        className="tabular"
      >
        <div style={{ display: 'flex', justifyContent: 'space-between' }}>
          <span>前端防抖折叠点击</span>
          <strong>{clientCoalesced} 次</strong>
        </div>
        <div style={{ display: 'flex', justifyContent: 'space-between' }}>
          <span>服务端写合并折叠</span>
          <strong>{metrics.totalCoalescedOps.toLocaleString()} 次</strong>
        </div>
        <div style={{ display: 'flex', justifyContent: 'space-between' }}>
          <span>用户级令牌桶限流拦截</span>
          <strong>{metrics.rateLimitedRequests} 次</strong>
        </div>
      </div>

      <div>
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 6,
            fontSize: 12,
            fontWeight: 600,
            color: 'var(--text-secondary)',
            marginBottom: 8,
          }}
        >
          <Layers size={14} />
          最近 Write-Behind 批量刷盘记录
        </div>
        {metrics.recentFlushes.length === 0 ? (
          <div style={{ fontSize: 12, color: 'var(--text-muted)', padding: '8px 0' }}>
            暂无刷盘记录，点击左侧点赞或启动压测触发异步批量落库。
          </div>
        ) : (
          <div className="flush-list tabular">
            {metrics.recentFlushes.map((entry, idx) => (
              <div key={`${entry.timestamp}-${idx}`} className="flush-row">
                <span>{formatTime(entry.timestamp)}</span>
                <span>
                  落库 <strong>{entry.recordsFlushed}</strong> 条 · {entry.targetsUpdated} 目标
                </span>
                <span>{entry.durationMs} ms</span>
              </div>
            ))}
          </div>
        )}
      </div>
    </aside>
  );
}
