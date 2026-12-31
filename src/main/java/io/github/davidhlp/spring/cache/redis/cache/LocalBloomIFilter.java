package io.github.davidhlp.spring.cache.redis.cache;

import io.github.davidhlp.spring.cache.redis.protection.bloom.filter.BloomIFilter;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Local Bloom bitmap with one read/write lock per cache name.
 * Pages are allocated on first write. A local miss cannot rule out a data-source hit.
 */
@Slf4j
@RequiredArgsConstructor
class LocalBloomIFilter implements BloomIFilter {

    private static final int PAGE_BITS = 4096;

    private final BloomFilterConfig config;
    private final ConcurrentMap<String, long[][]> localFilters = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ReadWriteLock> locks = new ConcurrentHashMap<>();

    private ReadWriteLock lockFor(String cacheName) {
        return locks.computeIfAbsent(cacheName, name -> new ReentrantReadWriteLock());
    }

    @Override
    public void add(String cacheName, String key) {
        if (cacheName == null || key == null) {
            return;
        }
        long[][] pages = pagesFor(cacheName);
        int[] positions = config.positionsFor(key);
        lockFor(cacheName).writeLock().lock();
        try {
            for (int position : positions) {
                int index = position / PAGE_BITS;
                long[] page = pages[index];
                if (page == null) {
                    int bits = Math.min(PAGE_BITS, config.getBitSize() - index * PAGE_BITS);
                    page = new long[Math.ceilDiv(bits, Long.SIZE)];
                    pages[index] = page;
                }
                page[position % PAGE_BITS / Long.SIZE] |= 1L << (position % Long.SIZE);
            }
        } finally {
            lockFor(cacheName).writeLock().unlock();
        }
        log.debug(
                "Local bloom add: cacheName={}, key={}, positions={}",
                cacheName,
                key,
                Arrays.toString(positions));
    }

    @Override
    public boolean mightContain(String cacheName, String key) {
        if (cacheName == null || key == null) {
            return false;
        }
        long[][] pages = localFilters.get(cacheName);
        if (pages == null) {
            return false;
        }
        int[] positions = config.positionsFor(key);
        lockFor(cacheName).readLock().lock();
        try {
            for (int position : positions) {
                long[] page = pages[position / PAGE_BITS];
                if (page == null || (page[position % PAGE_BITS / Long.SIZE] & (1L << (position % Long.SIZE))) == 0) {
                    log.debug(
                            "Local bloom miss: cacheName={}, key={}, position={}",
                            cacheName,
                            key,
                            position);
                    return false;
                }
            }
        } finally {
            lockFor(cacheName).readLock().unlock();
        }
        return true;
    }

    @Override
    public void clear(String cacheName) {
        if (cacheName != null) {
            long[][] pages = localFilters.get(cacheName);
            if (pages != null) {
                // Writers may already hold the page table while waiting for this lock.
                lockFor(cacheName).writeLock().lock();
                try {
                    Arrays.fill(pages, null);
                } finally {
                    lockFor(cacheName).writeLock().unlock();
                }
                log.debug("Local bloom filter cleared: cacheName={}", cacheName);
            }
        }
    }

    private long[][] pagesFor(String cacheName) {
        return localFilters.computeIfAbsent(cacheName, name -> new long[Math.ceilDiv(config.getBitSize(), PAGE_BITS)][]);
    }
}
