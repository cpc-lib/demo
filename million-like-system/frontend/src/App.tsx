import { useCallback, useEffect, useRef, useState } from 'react';
import { FeedItem, likeApi, SystemMetrics } from './api/likeApi';
import { HeaderBar } from './components/HeaderBar';
import { FeedList } from './components/FeedList';
import { MetricsPanel } from './components/MetricsPanel';
import { StressTestModal } from './components/StressTestModal';
import { useOptimisticLike } from './hooks/useOptimisticLike';

export function App() {
  const [userId, setUserId] = useState('user_1001');
  const [items, setItems] = useState<FeedItem[]>([]);
  const [metrics, setMetrics] = useState<SystemMetrics | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [flushing, setFlushing] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [stressOpen, setStressOpen] = useState(false);
  const lastFlushBatchesRef = useRef<number | null>(null);

  const loadAll = useCallback(
    async (uid: string, silent = false) => {
      if (!silent) setRefreshing(true);
      try {
        const [feedRes, metricsRes] = await Promise.allSettled([
          likeApi.getFeed(uid),
          likeApi.getMetrics(uid),
        ]);

        const errors: string[] = [];
        if (feedRes.status === 'fulfilled') {
          setItems(feedRes.value);
        } else {
          errors.push(
            feedRes.reason instanceof Error
              ? feedRes.reason.message
              : '无法加载热点内容流'
          );
        }

        if (metricsRes.status === 'fulfilled') {
          setMetrics(metricsRes.value);
          lastFlushBatchesRef.current = metricsRes.value.totalFlushBatches;
        } else {
          errors.push(
            metricsRes.reason instanceof Error
              ? metricsRes.reason.message
              : '无法加载监控指标'
          );
        }

        setErrorMsg(errors.length > 0 ? errors.join('；') : null);
      } finally {
        setLoading(false);
        setRefreshing(false);
      }
    },
    []
  );

  useEffect(() => {
    setLoading(true);
    loadAll(userId);
  }, [userId, loadAll]);

  const handleMetricsRefresh = useCallback(() => {
    likeApi.getMetrics(userId).then(setMetrics).catch(() => undefined);
  }, [userId]);

  const { toggle, isPending, getClientCoalescedCount } = useOptimisticLike(
    userId,
    setItems,
    setErrorMsg,
    handleMetricsRefresh
  );

  // 串行轮询监控（等待上一次完成后再定时，避免后端重启或 Debug 断点时请求堆积占满连接池）
  useEffect(() => {
    let active = true;
    let timerId: number | undefined;
    let controller: AbortController | null = null;

    const scheduleNext = () => {
      if (!active) return;
      timerId = window.setTimeout(pollOnce, 2500);
    };

    const pollOnce = async () => {
      if (!active) return;
      if (document.hidden) {
        scheduleNext();
        return;
      }

      controller = new AbortController();
      const timeoutId = window.setTimeout(() => controller?.abort(), 5000);
      try {
        const nextMetrics = await likeApi.getMetrics(userId, controller.signal);
        if (!active) return;
        setMetrics(nextMetrics);
        const prevBatches = lastFlushBatchesRef.current;
        lastFlushBatchesRef.current = nextMetrics.totalFlushBatches;
        if (prevBatches !== null && nextMetrics.totalFlushBatches > prevBatches) {
          const freshFeed = await likeApi.getFeed(userId, controller.signal);
          if (!active) return;
          setItems((prev) =>
            freshFeed.map((fresh) => {
              const local = prev.find((it) => it.id === fresh.id);
              if (local && isPending(fresh.id)) {
                return { ...fresh, liked: local.liked, likeCount: local.likeCount };
              }
              return fresh;
            })
          );
        }
      } catch {
        // ignore transient polling/abort errors
      } finally {
        window.clearTimeout(timeoutId);
        controller = null;
        scheduleNext();
      }
    };

    scheduleNext();

    return () => {
      active = false;
      if (timerId !== undefined) window.clearTimeout(timerId);
      controller?.abort();
    };
  }, [userId, isPending]);

  const handleManualFlush = async () => {
    setFlushing(true);
    try {
      await likeApi.manualFlush(userId);
      await loadAll(userId, true);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : '手动刷盘失败');
    } finally {
      setFlushing(false);
    }
  };

  return (
    <div className="app-shell">
      <HeaderBar
        userId={userId}
        onUserChange={setUserId}
        onOpenStressTest={() => setStressOpen(true)}
        onRefresh={() => loadAll(userId)}
        refreshing={refreshing}
      />

      {errorMsg && (
        <div className="toast-banner" role="alert">
          <span>{errorMsg}</span>
          <button
            type="button"
            className="btn btn-secondary"
            style={{ height: 28, padding: '0 10px', fontSize: 12 }}
            onClick={() => setErrorMsg(null)}
          >
            知道了
          </button>
        </div>
      )}

      <main className="main-grid">
        <section>
          <div className="section-header">
            <h2 className="section-title">热点内容流</h2>
            <span className="section-hint">点击点赞体验 0ms 乐观更新与连续狂点意图合并</span>
          </div>
          <FeedList items={items} loading={loading} onToggleLike={toggle} />
        </section>

        <section>
          <div className="section-header">
            <h2 className="section-title">架构实时遥测</h2>
            <span className="section-hint">L1 缓存 · 写合并 · 异步刷盘</span>
          </div>
          <MetricsPanel
            metrics={metrics}
            clientCoalesced={getClientCoalescedCount()}
            onManualFlush={handleManualFlush}
            flushing={flushing}
          />
        </section>
      </main>

      {stressOpen && (
        <StressTestModal
          userId={userId}
          items={items}
          onClose={() => setStressOpen(false)}
          onCompleted={() => loadAll(userId, true)}
        />
      )}
    </div>
  );
}

export default App;
