import { useCallback, useEffect, useRef } from 'react';
import { FeedItem, likeApi } from '../api/likeApi';

interface PendingIntent {
  timer: number;
  confirmedLiked: boolean;
  confirmedCount: number;
  desiredLiked: boolean;
}

/**
 * 百万级点赞前端核心 Hook：
 * 1. 乐观更新（Optimistic UI）：点击 0ms 反馈，立即切换高亮与计数；
 * 2. 防抖意图合并（Debounce + Coalescing）：连续狂点 250ms 内仅发送最终意图；若最终状态与服务端已确认状态一致，则零请求直返；
 * 3. 异常自动回滚（Rollback）：触发限流（429）或网络错误时平滑回滚至服务端确认态。
 */
export function useOptimisticLike(
  userId: string,
  setItems: React.Dispatch<React.SetStateAction<FeedItem[]>>,
  onError: (msg: string) => void,
  onSettled: () => void
) {
  const pendingMap = useRef<Map<number, PendingIntent>>(new Map());
  const coalescedCountRef = useRef<number>(0);
  const activeUserIdRef = useRef<string>(userId);

  useEffect(() => {
    activeUserIdRef.current = userId;
  }, [userId]);

  const toggle = useCallback(
    (item: FeedItem) => {
      const requestUserId = userId;
      const nextLiked = !item.liked;
      const nextCount = Math.max(0, item.likeCount + (nextLiked ? 1 : -1));

      // 1. 立即乐观更新 UI
      setItems((prev) =>
        prev.map((it) =>
          it.id === item.id ? { ...it, liked: nextLiked, likeCount: nextCount } : it
        )
      );

      // 2. 记录/合并意图
      const existing = pendingMap.current.get(item.id);
      const confirmedLiked = existing ? existing.confirmedLiked : item.liked;
      const confirmedCount = existing ? existing.confirmedCount : item.likeCount;

      if (existing) {
        window.clearTimeout(existing.timer);
        coalescedCountRef.current += 1;
      }

      const timer = window.setTimeout(async () => {
        const intent = pendingMap.current.get(item.id);
        pendingMap.current.delete(item.id);
        if (!intent) return;

        // 最终意图与服务端已确认状态一致，直接省掉一次网络请求
        if (intent.desiredLiked === intent.confirmedLiked) {
          return;
        }

        try {
          const resp = await likeApi.toggleLike(requestUserId, {
            bizType: item.bizType,
            targetId: item.id,
            like: intent.desiredLiked,
          });
          if (activeUserIdRef.current === requestUserId) {
            setItems((prev) =>
              prev.map((it) =>
                it.id === item.id
                  ? { ...it, liked: resp.liked, likeCount: resp.likeCount }
                  : it
              )
            );
          }
          onSettled();
        } catch (err) {
          // 3. 失败自动回滚
          if (activeUserIdRef.current === requestUserId) {
            setItems((prev) =>
              prev.map((it) =>
                it.id === item.id
                  ? { ...it, liked: intent.confirmedLiked, likeCount: intent.confirmedCount }
                  : it
              )
            );
          }
          onError(err instanceof Error ? err.message : '点赞请求失败，已自动回滚');
        }
      }, 240);

      pendingMap.current.set(item.id, {
        timer,
        confirmedLiked,
        confirmedCount,
        desiredLiked: nextLiked,
      });
    },
    [userId, setItems, onError, onSettled]
  );

  const isPending = useCallback((targetId: number) => pendingMap.current.has(targetId), []);

  return { toggle, isPending, getClientCoalescedCount: () => coalescedCountRef.current };
}
