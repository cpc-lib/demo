export interface FeedItem {
  id: number;
  bizType: string;
  title: string;
  summary: string;
  author: string;
  tag: string;
  createdAt: string;
  likeCount: number;
  liked: boolean;
  persistedCount: number;
}

export interface LikeActionResponse {
  bizType: string;
  targetId: number;
  userId: string;
  liked: boolean;
  changed: boolean;
  likeCount: number;
  shardIndex: number;
  latencyMs: number;
}

export interface FlushLogEntry {
  timestamp: string;
  recordsFlushed: number;
  targetsUpdated: number;
  durationMs: number;
}

export interface SystemMetrics {
  engineMode: string;
  shardCount: number;
  totalReadRequests: number;
  totalWriteRequests: number;
  rateLimitedRequests: number;
  l1CacheHitRate: number;
  l1CacheSize: number;
  pendingBufferSize: number;
  totalEnqueuedOps: number;
  totalCoalescedOps: number;
  totalFlushBatches: number;
  totalDbRecordsWritten: number;
  peakShavingRatio: number;
  recentFlushes: FlushLogEntry[];
}

export interface StressTestRequest {
  bizType: string;
  targetId: number;
  totalRequests: number;
  concurrency: number;
  uniqueUsers: number;
}

export interface StressTestResult {
  targetId: number;
  totalRequests: number;
  uniqueUsers: number;
  concurrency: number;
  effectiveChanges: number;
  idempotentSkips: number;
  elapsedMs: number;
  qps: number;
  p95Ms: number;
  p99Ms: number;
  finalLikeCount: number;
  pendingBufferSize: number;
}

import { getAccessToken } from '../auth/token';

const API_BASE = '/api/v1';

function authHeaders(userId: string): Record<string, string> {
  const token = getAccessToken(userId);
  return token ? { Authorization: `Bearer ${token}` } : {};
}

async function requestJson<T>(url: string, userId: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...authHeaders(userId),
      ...init?.headers,
    },
  });
  if (!res.ok) {
    let message = `请求失败 (${res.status})`;
    try {
      const body = await res.json();
      if (body?.message) message = body.message;
    } catch {
      // ignore json parse error
    }
    throw new Error(message);
  }
  return res.json() as Promise<T>;
}

export const likeApi = {
  getFeed(userId: string, signal?: AbortSignal): Promise<FeedItem[]> {
    return requestJson<FeedItem[]>(`${API_BASE}/feed`, userId, { signal });
  },

  toggleLike(
    userId: string,
    payload: {
      bizType: string;
      targetId: number;
      like: boolean;
    }
  ): Promise<LikeActionResponse> {
    return requestJson<LikeActionResponse>(`${API_BASE}/likes/toggle`, userId, {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  getMetrics(userId: string, signal?: AbortSignal): Promise<SystemMetrics> {
    return requestJson<SystemMetrics>(`${API_BASE}/system-status`, userId, { signal });
  },

  manualFlush(userId: string): Promise<FlushLogEntry> {
    return requestJson<FlushLogEntry>(`${API_BASE}/system-status/flush`, userId, {
      method: 'POST',
    });
  },

  runStressTest(userId: string, payload: StressTestRequest): Promise<StressTestResult> {
    return requestJson<StressTestResult>(`${API_BASE}/stress-test`, userId, {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },
};
