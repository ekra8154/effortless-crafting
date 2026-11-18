package com.reachcrafting.client;

/**
 * @param rescanAll open every container in reach, not only uncached ones
 *     ("Scan for more": the cache may be stale where hoppers feed chests)
 * @param onFinish told how many containers were scanned, or null
 */
record CacheWarmupRequest(String reason, boolean rescanAll, java.util.function.IntConsumer onFinish) {
	CacheWarmupRequest {
		reason = reason == null ? "cache_warmup" : reason;
	}

	CacheWarmupRequest(String reason) {
		this(reason, false, null);
	}
}
