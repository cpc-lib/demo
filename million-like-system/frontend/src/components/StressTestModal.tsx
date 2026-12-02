import { useState } from 'react';
import { X, Zap } from 'lucide-react';
import { FeedItem, likeApi, StressTestResult } from '../api/likeApi';

interface StressTestModalProps {
  userId: string;
  items: FeedItem[];
  onClose: () => void;
  onCompleted: () => void;
}

export function StressTestModal({ userId, items, onClose, onCompleted }: StressTestModalProps) {
  const [targetId, setTargetId] = useState<number>(items[0]?.id ?? 1);
  const [totalRequests, setTotalRequests] = useState<number>(5000);
  const [uniqueUsers, setUniqueUsers] = useState<number>(2000);
  const [concurrency, setConcurrency] = useState<number>(32);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<StressTestResult | null>(null);

  const handleRun = async (e: React.FormEvent) => {
    e.preventDefault();
    setRunning(true);
    setError(null);
    try {
      const res = await likeApi.runStressTest(userId, {
        bizType: 'POST',
        targetId,
        totalRequests,
        concurrency,
        uniqueUsers,
      });
      setResult(res);
      onCompleted();
    } catch (err) {
      setError(err instanceof Error ? err.message : '压测执行失败');
    } finally {
      setRunning(false);
    }
  };

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="高并发压测控制台">
      <div className="modal-card">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <div>
            <h2 style={{ margin: 0, fontSize: 18 }}>高并发热点压测实验室</h2>
            <p style={{ margin: '4px 0 0', fontSize: 12, color: 'var(--text-muted)' }}>
              模拟多线程并发向同一热点内容发起重复/独立用户点赞，验证分片幂等与写合并削峰
            </p>
          </div>
          <button
            type="button"
            className="btn btn-secondary"
            style={{ width: 32, height: 32, padding: 0 }}
            onClick={onClose}
            aria-label="关闭"
          >
            <X size={16} />
          </button>
        </div>

        <form onSubmit={handleRun}>
          <div className="form-grid">
            <div className="field full">
              <label htmlFor="stress-target">压测热点目标</label>
              <select
                id="stress-target"
                value={targetId}
                onChange={(e) => setTargetId(Number(e.target.value))}
              >
                {items.length > 0 ? (
                  items.map((it) => (
                    <option key={it.id} value={it.id}>
                      #{it.id} {it.title}
                    </option>
                  ))
                ) : (
                  <option value={1}>#1 默认热点内容</option>
                )}
              </select>
            </div>

            <div className="field">
              <label htmlFor="stress-total">总请求数 (100 - 50,000)</label>
              <input
                id="stress-total"
                type="number"
                min={100}
                max={50000}
                step={1}
                value={totalRequests}
                onChange={(e) => setTotalRequests(Number(e.target.value))}
              />
            </div>

            <div className="field">
              <label htmlFor="stress-users">独立用户数 (用于验证防重)</label>
              <input
                id="stress-users"
                type="number"
                min={10}
                max={50000}
                step={1}
                value={uniqueUsers}
                onChange={(e) => setUniqueUsers(Number(e.target.value))}
              />
            </div>

            <div className="field full">
              <label htmlFor="stress-conc">并发线程数 (1 - 64)</label>
              <input
                id="stress-conc"
                type="number"
                min={1}
                max={64}
                value={concurrency}
                onChange={(e) => setConcurrency(Number(e.target.value))}
              />
            </div>
          </div>

          {error && (
            <div style={{ color: 'var(--accent)', fontSize: 12, marginBottom: 12 }}>{error}</div>
          )}

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
            <button type="button" className="btn btn-secondary" onClick={onClose}>
              关闭
            </button>
            <button type="submit" className="btn btn-primary" disabled={running}>
              <Zap size={15} />
              {running ? '并发执行中...' : '开始压测'}
            </button>
          </div>
        </form>

        {result && (
          <div className="result-box tabular">
            <div>
              <div className="kpi-label">吞吐量 (QPS)</div>
              <div className="kpi-value accent" style={{ fontSize: 18 }}>
                {Math.round(result.qps).toLocaleString()}
              </div>
            </div>
            <div>
              <div className="kpi-label">P99 延迟</div>
              <div className="kpi-value" style={{ fontSize: 18 }}>
                {result.p99Ms} ms
              </div>
            </div>
            <div>
              <div className="kpi-label">总耗时</div>
              <div className="kpi-value" style={{ fontSize: 18 }}>
                {result.elapsedMs} ms
              </div>
            </div>
            <div>
              <div className="kpi-label">有效新增点赞</div>
              <div style={{ fontWeight: 600 }}>{result.effectiveChanges.toLocaleString()}</div>
            </div>
            <div>
              <div className="kpi-label">幂等防重拦截</div>
              <div style={{ fontWeight: 600 }}>{result.idempotentSkips.toLocaleString()}</div>
            </div>
            <div>
              <div className="kpi-label">待落库队列</div>
              <div style={{ fontWeight: 600 }}>{result.pendingBufferSize.toLocaleString()}</div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
