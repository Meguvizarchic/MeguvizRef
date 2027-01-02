// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.scope;

import io.github.jichuo1.meguviz.ref.api.descriptor.*;
import io.github.jichuo1.meguviz.ref.api.evidence.*;
import io.github.jichuo1.meguviz.ref.api.query.*;
import io.github.jichuo1.meguviz.ref.api.result.*;
import io.github.jichuo1.meguviz.ref.runtime.invoke.*;
import io.github.jichuo1.meguviz.ref.runtime.resolve.*;
import io.github.jichuo1.meguviz.ref.spi.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Synchronous code lifetime. close rejects new work without waiting for in-flight target methods. */
public final class CodeScope implements AutoCloseable {
    public enum State { OPEN, RETIRING, CLOSED }
    private static final int DEFAULT_CAPACITY = 4096;
    private static final int DEFAULT_SINGLE_FLIGHT_TIMEOUT_MILLIS = 2000;
    private static final boolean DEFAULT_NEGATIVE_CACHE = false;
    private static final boolean DEFAULT_RAW_CACHE = false;
    /** Immutable configuration for {@link #openWithOptions(ClassLoader, Options)}. */
    public static final class Options {
        private static final Options DEFAULTS = new Options(AccessPolicy.PRESERVE_JAVA_ACCESS, DEFAULT_CAPACITY,
                DEFAULT_SINGLE_FLIGHT_TIMEOUT_MILLIS, DEFAULT_NEGATIVE_CACHE, DEFAULT_RAW_CACHE, 0);
        private final AccessPolicy accessPolicy;
        private final int capacity;
        private final long singleFlightTimeoutMillis;
        private final boolean negativeCache;
        private final boolean rawCache;
        /** 0 means derived from {@link #capacity} via {@link #defaultNegativeCacheCapacity(int)}. */
        private final int negativeCacheCapacity;
        private Options(AccessPolicy accessPolicy, int capacity, long singleFlightTimeoutMillis, boolean negativeCache, boolean rawCache, int negativeCacheCapacity) {
            this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
            this.capacity = requireCapacity(capacity);
            if (singleFlightTimeoutMillis < 1L || singleFlightTimeoutMillis > 600000L) throw new IllegalArgumentException("singleFlightTimeoutMillis");
            if (negativeCacheCapacity != 0 && (negativeCacheCapacity < 1 || negativeCacheCapacity > 1000000)) throw new IllegalArgumentException("negativeCacheCapacity");
            this.singleFlightTimeoutMillis = singleFlightTimeoutMillis;
            this.negativeCache = negativeCache;
            this.rawCache = rawCache;
            this.negativeCacheCapacity = negativeCacheCapacity;
        }
        public static Options defaults() { return DEFAULTS; }
        public AccessPolicy accessPolicy() { return accessPolicy; }
        public int capacity() { return capacity; }
        public long singleFlightTimeoutMillis() { return singleFlightTimeoutMillis; }
        public boolean negativeCache() { return negativeCache; }
        public boolean rawCache() { return rawCache; }
        public int negativeCacheCapacity() { return negativeCacheCapacity > 0 ? negativeCacheCapacity : defaultNegativeCacheCapacity(capacity); }
        public Options withAccessPolicy(AccessPolicy policy) { return new Options(policy, capacity, singleFlightTimeoutMillis, negativeCache, rawCache, negativeCacheCapacity); }
        public Options withCapacity(int value) { return new Options(accessPolicy, value, singleFlightTimeoutMillis, negativeCache, rawCache, negativeCacheCapacity); }
        public Options withSingleFlightTimeoutMillis(long millis) { return new Options(accessPolicy, capacity, millis, negativeCache, rawCache, negativeCacheCapacity); }
        public Options withNegativeCache(boolean enabled) { return new Options(accessPolicy, capacity, singleFlightTimeoutMillis, enabled, rawCache, negativeCacheCapacity); }
        public Options withRawCache(boolean enabled) { return new Options(accessPolicy, capacity, singleFlightTimeoutMillis, negativeCache, enabled, negativeCacheCapacity); }
        public Options withNegativeCacheCapacity(int value) {
            if (value < 1 || value > 1000000) throw new IllegalArgumentException("negativeCacheCapacity");
            return new Options(accessPolicy, capacity, singleFlightTimeoutMillis, negativeCache, rawCache, value);
        }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Options)) return false;
            Options o = (Options) other;
            return accessPolicy == o.accessPolicy && capacity == o.capacity
                    && singleFlightTimeoutMillis == o.singleFlightTimeoutMillis
                    && negativeCache == o.negativeCache && rawCache == o.rawCache
                    && negativeCacheCapacity() == o.negativeCacheCapacity();
        }
        @Override public int hashCode() {
            int value = Objects.hashCode(accessPolicy);
            value = 31 * value + capacity;
            value = 31 * value + Long.hashCode(singleFlightTimeoutMillis);
            value = 31 * value + (negativeCache ? 1231 : 1237);
            value = 31 * value + (rawCache ? 1231 : 1237);
            return 31 * value + negativeCacheCapacity();
        }
    }
    /** Number of lock-free hot query slots kept alongside {@link #recent} for alternating positive cache hits. */
    private static final int RECENT_SLOTS = 8;
    /** Sign bit of every admission word; set exactly once per word by close, under the lock. */
    private static final int CLOSING = Integer.MIN_VALUE;
    /** Bit 30 of the base word only: set under the lock right after {@link #cells} is published. */
    private static final int INFLATED = 1 << 30;
    /** In-flight count bits of an admission word. */
    private static final int COUNT = INFLATED - 1;
    /** Admission word id of {@link #admission}; cell ids are 1..{@link #CELLS}. */
    private static final int BASE = 0;
    /** Power of two at least the processor count (2..64), like Striped64's table bound. */
    private static final int CELLS = cellCount(Runtime.getRuntime().availableProcessors());
    /**
     * Cells sit 8 counters apart, about 128 bytes when the table is laid out in order, with a leading and trailing pad;
     * the idle counters between them only keep cells off a shared cache line. Not an AtomicIntegerArray: contended calls
     * measured several times slower with one on Android 13 before JIT compiled the caller.
     */
    private static final int STRIDE = 8;
    /**
     * Index of the drain hand-off counter inside the leading pad of {@link #cells}: admission words that still held
     * work at close, plus one for close itself. Written before the first CLOSING bit; the last releaser of each busy
     * word and close each take one share, and whoever takes the last closes the providers. Rejected callers never
     * touch it. Without cells the base word's last releaser alone is the hand-off, as before.
     */
    private static final int PENDING = 0;
    /** In-process identities: a per-load random prefix plus a sequence, without SecureRandom per scope. */
    private static final String IDENTITY_HEAD = new UUID(new SplittableRandom().nextLong(), 0).toString().substring(0, 19);
    private static final AtomicLong IDENTITY_SEQUENCE = new AtomicLong();
    private final Object lock = new Object();
    private final AccessPolicy accessPolicy;
    private final int capacity;
    private final int negativeCacheCapacity;
    private final int singleFlightTimeoutMillis;
    private final boolean negativeCache, rawCache;
    /**
     * Base admission word: in-flight resolutions/invocations in the low 30 bits, INFLATED in bit 30, CLOSING in the
     * sign bit. Plan calls CAS the count only while CLOSING and INFLATED are clear, so the uncontended path reads one
     * word; resolutions increment it under the lock while OPEN. Until a plan call's CAS on it fails, this is the only
     * admission word and close's getAndAdd is the single linearization point.
     */
    private final AtomicInteger admission = new AtomicInteger();
    /**
     * Padded per-thread admission cells (count and CLOSING, no INFLATED bit), created under the lock once a plan call's
     * CAS on the base word has failed twice in a row (observed contention) and never replaced. Once the base word
     * shows INFLATED, plan calls count in a cell chosen by thread id, after that read found the base word open. close
     * sets CLOSING on the base word first and then on every cell,
     * so a call that starts after any caller was rejected finds the base word closed: rejections never precede an
     * admission. A scope that never sees contention never allocates them.
     */
    private volatile AtomicInteger[] cells;
    private ClassLoader loader;
    private State state = State.OPEN;
    private String identity;
    private long codeEpoch, nextSlot = 1, cacheHits;
    private boolean resolved;
    private Map<QuerySpec, ResolutionResult> cache;
    private Map<QuerySpec, ResolutionResult> negativeCacheMap;
    private Map<QuerySpec, RawResolution> rawCacheMap;
    private Map<QuerySpec, RawResolution> rawNegativeCacheMap;
    /**
     * Lock-free view of the cache's most recently used entry. Set under the lock by a cache hit, cleared by every put
     * (the new entry becomes the tail) and with the cache, so whenever it is non-null it is the LRU tail and serving it
     * leaves the eviction order unchanged. A scope whose results are never hit allocates nothing for it.
     */
    private volatile Recent recent;
    /**
     * Copy-on-write 8-slot lock-free hot table for alternating positive queries while {@code capacity > RECENT_SLOTS};
     * flushed into approximate LRU order and cleared before an eviction, then rebuilt automatically on subsequent hits,
     * and cleared on epoch/close.
     */
    private volatile Recent[] recentTable;
    /** Hits served from {@link #recent} or {@link #recentTable}, created with the first memo; diagnostics add its sum to cacheHits. */
    private LongAdder recentHits;
    private Map<Member, Slot> memberSlots;
    /** Current identity, epoch and append-only slot table; replaced under the lock, read lock-free by plan calls. */
    private volatile Bindings bindings = Bindings.CLOSED;
    /** Created on the first cache miss and dropped by advanceCodeEpoch; diagnostics treat null as empty. */
    private ReflectionResolver resolver;
    /** Keys are QuerySpec for token resolves and RawKey for resolveRaw; values are the matching result type. */
    private QueryCoordinator<Object, Object> coordinator;
    private ProviderRegistry providers;
    private String codeFingerprint;
    private volatile String closeFailureType;
    private CodeScope(ClassLoader loader, AccessPolicy accessPolicy, int capacity, int singleFlightTimeoutMillis, boolean negativeCache, boolean rawCache, int negativeCacheCapacity) {
        this.capacity = requireCapacity(capacity);
        this.negativeCacheCapacity = negativeCacheCapacity;
        this.loader = loader; this.accessPolicy = Objects.requireNonNull(accessPolicy);
        this.singleFlightTimeoutMillis = singleFlightTimeoutMillis;
        this.negativeCache = negativeCache; this.rawCache = rawCache;
    }
    private static int requireCapacity(int capacity) {
        if (capacity < 1 || capacity > 1000000) throw new IllegalArgumentException("capacity");
        return capacity;
    }
    private static int defaultNegativeCacheCapacity(int capacity) {
        return Math.min(512, Math.max(16, capacity / 4));
    }
    /** The text of {@code UUID(prefix, sequence)} in two allocations; Android's UUID.toString builds a dozen per call. */
    private static String newIdentity() {
        char[] text = new char[36];
        IDENTITY_HEAD.getChars(0, 19, text, 0);
        long sequence = IDENTITY_SEQUENCE.incrementAndGet();
        for (int i = 35; i >= 19; i--) {
            if (i == 23) { text[i] = '-'; continue; }
            text[i] = Character.forDigit((int) sequence & 15, 16);
            sequence >>>= 4;
        }
        return new String(text);
    }
    public static CodeScope open(ClassLoader loader) {
        return new CodeScope(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, DEFAULT_CAPACITY,
                DEFAULT_SINGLE_FLIGHT_TIMEOUT_MILLIS, DEFAULT_NEGATIVE_CACHE, DEFAULT_RAW_CACHE, defaultNegativeCacheCapacity(DEFAULT_CAPACITY));
    }
    /** Default capacity {@value #DEFAULT_CAPACITY} with an explicit access policy. */
    public static CodeScope open(ClassLoader loader, AccessPolicy accessPolicy) {
        return new CodeScope(loader, accessPolicy, DEFAULT_CAPACITY,
                DEFAULT_SINGLE_FLIGHT_TIMEOUT_MILLIS, DEFAULT_NEGATIVE_CACHE, DEFAULT_RAW_CACHE, defaultNegativeCacheCapacity(DEFAULT_CAPACITY));
    }
    public static CodeScope open(ClassLoader loader, AccessPolicy accessPolicy, int capacity) {
        return new CodeScope(loader, accessPolicy, capacity,
                DEFAULT_SINGLE_FLIGHT_TIMEOUT_MILLIS, DEFAULT_NEGATIVE_CACHE, DEFAULT_RAW_CACHE, defaultNegativeCacheCapacity(capacity));
    }
    public static CodeScope openWithOptions(ClassLoader loader, Options options) {
        Objects.requireNonNull(options, "options");
        return new CodeScope(loader, options.accessPolicy(), options.capacity(), (int) options.singleFlightTimeoutMillis(), options.negativeCache(), options.rawCache(), options.negativeCacheCapacity());
    }
    public AccessPolicy accessPolicy() { return accessPolicy; }
    public boolean usesLoader(ClassLoader candidate) { synchronized (lock) { return state == State.OPEN && loader == candidate; } }
    /**
     * One locked evaluation of {@code usesLoader(candidate) && identity().equals(expectedIdentity) && codeEpoch() == expectedEpoch}.
     * A null identity never matches.
     */
    public boolean isCurrent(ClassLoader candidate, String expectedIdentity, long expectedEpoch) {
        synchronized (lock) { return state == State.OPEN && loader == candidate && identity != null && identity.equals(expectedIdentity) && codeEpoch == expectedEpoch; }
    }
    public State state() { synchronized (lock) { return state; } }
    public long codeEpoch() { synchronized (lock) { return codeEpoch; } }
    public String identity() { synchronized (lock) { return currentIdentity(); } }
    /**
     * Caller holds the lock. Created on first use, together with this epoch's slot table: a scope used only through
     * resolveRaw needs neither. Until then every token is foreign, which the identity-less table already rejects.
     */
    private String currentIdentity() {
        if (identity == null) {
            String created = newIdentity();
            if (state == State.OPEN) bindings = new Bindings(created, codeEpoch, nextSlot, capacity);
            identity = created; // last, so a failed allocation above is retried instead of leaving no table
        }
        return identity;
    }
    /** Provider teardown failures remain observable without replacing an in-flight target's exception. */
    public String closeFailureType() { return closeFailureType; }
    /** Registry ownership transfers once, before resolution; create a new scope to install a new snapshot. */
    public void installProviders(ProviderRegistry registry, CodeIdentity codeIdentity) {
        Objects.requireNonNull(registry); Objects.requireNonNull(codeIdentity);
        if (codeIdentity.strength() != CodeIdentity.Strength.STRONG) throw new IllegalArgumentException("provider requires strong code identity");
        synchronized (lock) {
            if (state != State.OPEN || resolved || providers != null) throw new IllegalStateException("provider snapshot already frozen");
            registry.claim(); providers = registry; codeFingerprint = codeIdentity.fingerprint();
        }
    }
    public ResolutionResult resolve(QuerySpec query) {
        Objects.requireNonNull(query);
        // A non-null memo was read before close/epoch cleared it, so this hit is ordered before that change.
        Recent last = recent;
        if (last != null && last.matches(query) && !Thread.currentThread().isInterrupted()) {
            if (!last.touched) last.touched = true;
            last.hits.increment();
            return last.result;
        }
        Recent[] hot = recentTable;
        if (hot != null && !Thread.currentThread().isInterrupted()) {
            Recent slot = hot[recentSlot(hot, query)];
            if (slot != null && slot.matches(query)) {
                if (!slot.touched) slot.touched = true;
                slot.hits.increment();
                return slot.result;
            }
        }
        Context context;
        synchronized (lock) {
            if (state != State.OPEN) return failure(query, ResolutionStatus.STALE, "scope_closed");
            if (Thread.currentThread().isInterrupted()) return failure(query, ResolutionStatus.CANCELLED, "interrupted");
            resolved = true;
            ResolutionResult cached = cached(query);
            if (cached != null) { cacheHits++; return cached; }
            context = context();
            admission.incrementAndGet(); // OPEN under the lock, so CLOSING cannot be set concurrently
        }
        try { return (ResolutionResult) coordinate(context, query, query, singleFlightTimeoutMillis, () -> resolveUncached(query, context)); }
        finally { release(BASE); }
    }
    /**
     * Same lookup, statuses and receipt as {@link #resolve}, but returns raw members without creating bindings,
     * so it never reports binding_capacity. A cached token result for an equal query is reused; when
     * {@link Options#rawCache()} is enabled, prepared raw results are also cached up to scope capacity.
     * Each returned member is prepared like {@link #exportRaw}: under TRY_SUPPRESS_JAVA_CHECKS the first rejected
     * setAccessible throws IllegalAccessException. The members are an explicit ownership escape and survive close.
     */
    public RawResolution resolveRaw(QuerySpec query) throws IllegalAccessException {
        Objects.requireNonNull(query);
        Context context = null;
        RawResolution hit = null;
        long hitEpoch = 0;
        ReflectionResolver hitResolver = null;
        synchronized (lock) {
            if (state != State.OPEN) return RawResolution.failed(failure(query, ResolutionStatus.STALE, "scope_closed"));
            if (Thread.currentThread().isInterrupted()) return RawResolution.failed(failure(query, ResolutionStatus.CANCELLED, "interrupted"));
            resolved = true;
            RawResolution cachedRaw = cachedRaw(query);
            if (cachedRaw != null) { cacheHits++; return cachedRaw; }
            ResolutionResult cached = cachedWithoutMemo(query);
            if (cached != null) {
                hit = raw(cached);
                cacheHits++;
                if (accessPolicy == AccessPolicy.PRESERVE_JAVA_ACCESS || cached.members().isEmpty()) {
                    if (rawCache && cached.members().isEmpty()
                            && isNegativeCacheable(hit.status(), hit.receipt().coverage(), hit.receipt().reason())) {
                        putRawNegative(query, hit);
                    }
                    return hit;
                }
                hitEpoch = codeEpoch;
                hitResolver = resolver;
            } else context = context();
            admission.incrementAndGet(); // access preparation or uncached resolution counts as in-flight work
        }
        try {
            RawResolution result = hit;
            if (result == null) {
                Context miss = context;
                Object value = coordinate(miss, new RawKey(query), query, singleFlightTimeoutMillis, () -> resolveUncachedRaw(query, miss));
                result = value instanceof RawResolution ? (RawResolution) value : RawResolution.failed((ResolutionResult) value);
            }
            // prepareAccess does nothing under the other policy, so a large ALL result is not walked a second time.
            if (accessPolicy == AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS) for (Member member : result.members()) prepareAccess(member);
            if (rawCache) {
                boolean positive = isPositiveCacheable(result.status(), result.receipt().coverage());
                boolean negative = !positive && isNegativeCacheable(result.status(), result.receipt().coverage(), result.receipt().reason());
                if (positive || negative) {
                    synchronized (lock) {
                        boolean stillCurrent = context != null ? current(context)
                                : (state == State.OPEN && codeEpoch == hitEpoch && resolver == hitResolver);
                        if (stillCurrent) {
                            if (positive) {
                                if (rawCacheMap == null) rawCacheMap = new LinkedHashMap<>(16, .75f, true);
                                rawCacheMap.put(query, result);
                                if (rawCacheMap.size() > capacity) rawCacheMap.remove(rawCacheMap.keySet().iterator().next());
                            } else {
                                putRawNegative(query, result);
                            }
                        }
                    }
                }
            }
            return result;
        } finally { release(BASE); }
    }
    /** Caller holds the lock with the scope OPEN. */
    private Context context() {
        if (resolver == null) { resolver = new ReflectionResolver(capacity); coordinator = new QueryCoordinator<>(Math.min(capacity, 256)); }
        return new Context(loader, codeEpoch, resolver, coordinator, providers, codeFingerprint);
    }
    /** Caller holds the lock; cached tokens always belong to the current bindings. */
    private RawResolution raw(ResolutionResult cached) {
        List<ResolvedMember> tokens = cached.members();
        int count = tokens.size();
        List<Member> members;
        if (count == 0) members = Collections.emptyList();
        else if (count == 1) members = Collections.singletonList(bindings.find(tokens.get(0)).member);
        else {
            members = new ArrayList<>(count);
            for (ResolvedMember token : tokens) members.add(bindings.find(token).member);
        }
        return new RawResolution(cached.status(), members, cached.receipt());
    }
    /** Single-flight miss shared by both result shapes; coordinator failures map to the same incomplete results. */
    private static Object coordinate(Context context, Object key, QuerySpec query, long timeoutMillis, java.util.function.Supplier<Object> work) {
        try {
            return context.coordinator.execute(key, work, timeoutMillis, interrupted -> {
                Thread.currentThread().interrupt();
                return failure(query, ResolutionStatus.CANCELLED, "wait_interrupted", ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); return failure(query, ResolutionStatus.CANCELLED, "wait_interrupted");
        } catch (TimeoutException e) { return failure(query, ResolutionStatus.PARTIAL, "single_flight_timeout"); }
        catch (CancellationException e) { return failure(query, ResolutionStatus.STALE, "scope_invalidated"); }
        catch (RejectedExecutionException e) { return failure(query, ResolutionStatus.PARTIAL, "single_flight_capacity"); }
        catch (IllegalStateException e) {
            if ("recursive or cyclic query".equals(e.getMessage())) return failure(query, ResolutionStatus.PARTIAL, "recursive_or_cyclic_query");
            throw e;
        }
    }
    private RawResolution resolveUncachedRaw(QuerySpec query, Context context) {
        synchronized (lock) {
            if (!current(context)) return RawResolution.failed(failure(query, ResolutionStatus.STALE, "scope_invalidated"));
            RawResolution cachedRaw = cachedRaw(query);
            if (cachedRaw != null) { cacheHits++; return cachedRaw; }
            ResolutionResult cached = cachedWithoutMemo(query);
            if (cached != null) { cacheHits++; return raw(cached); }
        }
        ReflectionResolver.Outcome outcome = context.resolver.resolve(query, context.loader, context.providers, context.codeFingerprint);
        synchronized (lock) {
            // Nothing is published here; the lock orders the currency check against close and epoch changes.
            if (!current(context)) return RawResolution.failed(failure(query, ResolutionStatus.STALE, "scope_invalidated"));
            int entryCount = outcome.entries.size();
            List<Member> members;
            List<MemberDescriptor> descriptors;
            if (entryCount == 0) {
                members = Collections.emptyList();
                descriptors = Collections.emptyList();
            } else if (entryCount == 1) {
                ReflectionResolver.Entry entry = outcome.entries.get(0);
                members = Collections.singletonList(entry.member);
                descriptors = Collections.singletonList(entry.descriptor);
            } else {
                members = new ArrayList<>(entryCount);
                descriptors = new ArrayList<>(entryCount);
                for (ReflectionResolver.Entry entry : outcome.entries) { members.add(entry.member); descriptors.add(entry.descriptor); }
            }
            return new RawResolution(outcome.status, members, new ResolutionReceipt(query.summary(), query.selection(), outcome.status, outcome.coverage, descriptors, outcome.reason, outcome.cause));
        }
    }
    private ResolutionResult resolveUncached(QuerySpec query, Context context) {
        synchronized (lock) {
            if (!current(context)) return failure(query, ResolutionStatus.STALE, "scope_invalidated");
            ResolutionResult cached = cached(query);
            if (cached != null) { cacheHits++; return cached; }
        }
        ReflectionResolver.Outcome outcome = context.resolver.resolve(query, context.loader, context.providers, context.codeFingerprint);
        synchronized (lock) {
            if (!current(context)) return failure(query, ResolutionStatus.STALE, "scope_invalidated");
            // Declared tables are disjoint by declaring class. Public and provider results are deduplicated by Member.
            int entryCount = outcome.entries.size();
            Bindings table = bindings;
            if ((long) table.size + entryCount > capacity) {
                int missing;
                if (memberSlots == null) missing = entryCount;
                else {
                    missing = 0;
                    for (ReflectionResolver.Entry entry : outcome.entries) if (!memberSlots.containsKey(entry.member)) missing++;
                }
                if ((long) table.size + missing > capacity) {
                    if (outcome.status == ResolutionStatus.CANCELLED) {
                        ResolutionReceipt receipt = new ResolutionReceipt(query.summary(), query.selection(), outcome.status, outcome.coverage, Collections.emptyList(), outcome.reason, outcome.cause);
                        return new ResolutionResult(outcome.status, Collections.emptyList(), receipt);
                    }
                    return failure(query, ResolutionStatus.PARTIAL, "binding_capacity");
                }
            }
            List<ResolvedMember> members;
            List<MemberDescriptor> descriptors;
            if (entryCount == 0) {
                members = Collections.emptyList();
                descriptors = Collections.emptyList();
            } else {
                if (memberSlots == null) memberSlots = new HashMap<>();
                if (entryCount == 1) {
                    ReflectionResolver.Entry entry = outcome.entries.get(0);
                    members = Collections.singletonList(token(entry));
                    descriptors = Collections.singletonList(entry.descriptor);
                } else {
                    members = new ArrayList<>(entryCount);
                    descriptors = new ArrayList<>(entryCount);
                    for (ReflectionResolver.Entry entry : outcome.entries) { members.add(token(entry)); descriptors.add(entry.descriptor); }
                }
            }
            ResolutionReceipt receipt = new ResolutionReceipt(query.summary(), query.selection(), outcome.status, outcome.coverage, descriptors, outcome.reason, outcome.cause);
            ResolutionResult result = new ResolutionResult(outcome.status, members, receipt);
            if (isPositiveCacheable(outcome.status, outcome.coverage)) {
                if (cache == null) cache = new LinkedHashMap<>(16, .75f, true);
                if (recentTable != null && cache.size() >= capacity && !cache.containsKey(query)) flushAndClearRecentTable();
                cache.put(query, result); if (recent != null) recent = null;
                if (cache.size() > capacity) cache.remove(cache.keySet().iterator().next());
            } else if (isNegativeCacheable(outcome.status, outcome.coverage, outcome.reason)) {
                if (negativeCacheMap == null) negativeCacheMap = new LinkedHashMap<>(16, .75f, true);
                negativeCacheMap.put(query, result);
                if (negativeCacheMap.size() > negativeCacheCapacity) negativeCacheMap.remove(negativeCacheMap.keySet().iterator().next());
            }
            return result;
        }
    }
    /**
     * Caller holds the lock and has checked the binding capacity. Tokens share the slot's (equal) descriptor instance so
     * plan calls usually pass the identity check.
     */
    private ResolvedMember token(ReflectionResolver.Entry entry) {
        String scopeId = currentIdentity(); // before append: it installs this epoch's table
        Slot slot = memberSlots.get(entry.member);
        if (slot == null) { slot = new Slot(nextSlot++, entry.member, entry.descriptor); memberSlots.put(entry.member, slot); bindings.append(slot); }
        return new ResolvedMember(scopeId, codeEpoch, slot.number, slot.descriptor);
    }
    private static boolean isPositiveCacheable(ResolutionStatus status, Coverage coverage) {
        return coverage.complete() && (status == ResolutionStatus.RESOLVED || status == ResolutionStatus.ALL_MATCHES);
    }
    private boolean isNegativeCacheable(ResolutionStatus status, Coverage coverage, String reason) {
        if (!negativeCache) return false;
        if (status == ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE && coverage.complete()) return true;
        return status == ResolutionStatus.UNAVAILABLE && ("not_found_or_filtered".equals(reason)
                || "owner_type_unavailable".equals(reason) || "method_return_mismatch".equals(reason)
                || "field_type_mismatch".equals(reason));
    }
    /** Caller holds the lock. Every access-ordered positive hit moves the entry to the tail, so the memo follows it. */
    private ResolutionResult cached(QuerySpec query) {
        if (cache != null) {
            ResolutionResult cached = cache.get(query);
            if (cached != null) { Recent last = recent; if (last == null || last.result != cached) remember(query, cached); return cached; }
        }
        return negativeCacheMap == null ? null : negativeCacheMap.get(query);
    }
    /** Caller holds the lock. Serves a token-cache hit for resolveRaw without allocating memo structures, while preserving recent's LRU-tail invariant. */
    private ResolutionResult cachedWithoutMemo(QuerySpec query) {
        if (cache != null) {
            ResolutionResult cached = cache.get(query);
            if (cached != null) { if (recent != null && recent.result != cached) recent = null; return cached; }
        }
        return negativeCacheMap == null ? null : negativeCacheMap.get(query);
    }
    /** Caller holds the lock. Checks positive then negative raw caches. */
    private RawResolution cachedRaw(QuerySpec query) {
        if (rawCacheMap != null) {
            RawResolution cached = rawCacheMap.get(query);
            if (cached != null) return cached;
        }
        return rawNegativeCacheMap == null ? null : rawNegativeCacheMap.get(query);
    }
    /** Caller holds the lock. Stores a bounded negative raw result without disturbing positive caches. */
    private void putRawNegative(QuerySpec query, RawResolution result) {
        if (rawNegativeCacheMap == null) rawNegativeCacheMap = new LinkedHashMap<>(16, .75f, true);
        rawNegativeCacheMap.put(query, result);
        if (rawNegativeCacheMap.size() > negativeCacheCapacity) rawNegativeCacheMap.remove(rawNegativeCacheMap.keySet().iterator().next());
    }
    private void remember(QuerySpec query, ResolutionResult result) {
        if (recentHits == null) recentHits = new LongAdder();
        Recent[] table = recentTable;
        if (table != null) {
            Recent existing = table[recentSlot(table, query)];
            if (existing != null && existing.result == result && existing.matches(query)) {
                recent = existing;
                return;
            }
        }
        Recent entry = new Recent(query, result, recentHits);
        if (capacity > RECENT_SLOTS && cache != null) {
            if (table == null && recent != null) {
                table = new Recent[RECENT_SLOTS];
                Recent prev = recent;
                table[recentSlot(table, prev.query)] = prev;
                table[recentSlot(table, query)] = entry;
                recentTable = table;
            } else if (table != null) {
                int idx = recentSlot(table, query);
                Recent old = table[idx];
                if (old != null && old.result != result && old.touched) {
                    cache.get(old.query);
                    cache.get(entry.query);
                }
                Recent[] next = table.clone();
                next[idx] = entry;
                recentTable = next;
            }
        }
        recent = entry;
    }
    private void flushAndClearRecentTable() {
        Recent[] table = recentTable;
        recentTable = null;
        if (table == null || cache == null) return;
        for (Recent entry : table) {
            if (entry != null && entry.touched) cache.get(entry.query);
        }
    }
    /**
     * Slot already holding the query, else the first free slot in probe order, else the home slot to overwrite. Entries
     * are never removed one by one, so a free slot ends the probe.
     */
    private static int recentSlot(Recent[] table, QuerySpec query) {
        int hash = query.hashCode();
        int home = (hash ^ (hash >>> 16)) & (RECENT_SLOTS - 1);
        for (int i = 0; i < RECENT_SLOTS; i++) {
            int slot = (home + i) & (RECENT_SLOTS - 1);
            Recent entry = table[slot];
            if (entry == null || entry.matches(query)) return slot;
        }
        return home;
    }
    /** advanceCodeEpoch drops the resolver, so the instance also tells a wrapped epoch apart. */
    private boolean current(Context context) { return state == State.OPEN && codeEpoch == context.epoch && resolver == context.resolver; }
    private static ResolutionResult failure(QuerySpec query, ResolutionStatus status, String reason) {
        return failure(query, status, reason, ResolutionReceipt.InterruptionOrigin.UNKNOWN);
    }
    private static ResolutionResult failure(QuerySpec query, ResolutionStatus status, String reason, ResolutionReceipt.InterruptionOrigin origin) {
        Coverage coverage = new Coverage("java-visible:" + query.owner() + ":" + query.hierarchy(), false, 0, reason);
        return new ResolutionResult(status, Collections.emptyList(), new ResolutionReceipt(query.summary(), query.selection(), status, coverage, Collections.emptyList(), reason, null, origin));
    }
    public MethodPlan bindMethod(ResolvedMember member) throws IllegalAccessException { prepare(member, MemberKind.METHOD); return new MethodPlan(this, member); }
    public FieldPlan bindField(ResolvedMember member) throws IllegalAccessException { prepare(member, MemberKind.FIELD); return new FieldPlan(this, member); }
    public ConstructorPlan bindConstructor(ResolvedMember member) throws IllegalAccessException { prepare(member, MemberKind.CONSTRUCTOR); return new ConstructorPlan(this, member); }
    /** {@code bindMethod(resolve(query).requireSingle())}: only a RESOLVED single result binds, otherwise ResolutionException. */
    public MethodPlan bindMethod(QuerySpec query) throws IllegalAccessException { return bindMethod(resolve(query).requireSingle()); }
    /** {@code bindField(resolve(query).requireSingle())}. */
    public FieldPlan bindField(QuerySpec query) throws IllegalAccessException { return bindField(resolve(query).requireSingle()); }
    /** {@code bindConstructor(resolve(query).requireSingle())}. */
    public ConstructorPlan bindConstructor(QuerySpec query) throws IllegalAccessException { return bindConstructor(resolve(query).requireSingle()); }
    private void prepare(ResolvedMember token, MemberKind kind) throws IllegalAccessException {
        Objects.requireNonNull(token, "member");
        if (token.descriptor().kind() != kind) throw new IllegalArgumentException("wrong member kind");
        Member member = bindings.find(token).member;
        int word = admit();
        try { prepareAccess(member); } finally { release(word); }
    }
    private void prepareAccess(Member member) throws IllegalAccessException {
        if (accessPolicy != AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS) return;
        try { ((AccessibleObject) member).setAccessible(true); }
        catch (RuntimeException e) {
            IllegalAccessException denied = new IllegalAccessException("public access suppression rejected: " + member.getName()); denied.initCause(e); throw denied;
        }
    }
    /** Deliberate ownership escape: this raw reference can outlive close and retain its defining loader. */
    public Member exportRaw(ResolvedMember token) throws IllegalAccessException {
        Member member = bindings.find(token).member;
        int word = admit();
        try { prepareAccess(member); return member; } finally { release(word); }
    }
    /*
     * Lock-free admission. The token is checked against one bindings snapshot, then admit() counts the call in an
     * admission word whose CLOSING bit is clear. A snapshot read before admission cannot be a closed one: close sets
     * every CLOSING bit before replacing it. A call admitted with a snapshot read just before advanceCodeEpoch is
     * ordered before that epoch change.
     */
    public Object invokeMethod(ResolvedMember token, Object receiver, Object[] arguments) throws IllegalAccessException, InvocationTargetException {
        Member member = bindings.find(token).member;
        if (!(member instanceof Method)) throw new IllegalArgumentException("wrong member kind");
        int word = admit();
        try { return ((Method) member).invoke(receiver, arguments); } finally { release(word); }
    }
    private Field field(ResolvedMember token) {
        Member member = bindings.find(token).member;
        if (!(member instanceof Field)) throw new IllegalArgumentException("wrong member kind");
        return (Field) member;
    }
    public Object getField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.get(receiver); } finally { release(word); }
    }
    public void setField(ResolvedMember token, Object receiver, Object value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.set(receiver, value); } finally { release(word); }
    }
    public boolean getBooleanField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getBoolean(receiver); } finally { release(word); }
    }
    public void setBooleanField(ResolvedMember token, Object receiver, boolean value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setBoolean(receiver, value); } finally { release(word); }
    }
    public byte getByteField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getByte(receiver); } finally { release(word); }
    }
    public void setByteField(ResolvedMember token, Object receiver, byte value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setByte(receiver, value); } finally { release(word); }
    }
    public char getCharField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getChar(receiver); } finally { release(word); }
    }
    public void setCharField(ResolvedMember token, Object receiver, char value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setChar(receiver, value); } finally { release(word); }
    }
    public short getShortField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getShort(receiver); } finally { release(word); }
    }
    public void setShortField(ResolvedMember token, Object receiver, short value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setShort(receiver, value); } finally { release(word); }
    }
    public int getIntField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getInt(receiver); } finally { release(word); }
    }
    public void setIntField(ResolvedMember token, Object receiver, int value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setInt(receiver, value); } finally { release(word); }
    }
    public long getLongField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getLong(receiver); } finally { release(word); }
    }
    public void setLongField(ResolvedMember token, Object receiver, long value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setLong(receiver, value); } finally { release(word); }
    }
    public float getFloatField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getFloat(receiver); } finally { release(word); }
    }
    public void setFloatField(ResolvedMember token, Object receiver, float value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setFloat(receiver, value); } finally { release(word); }
    }
    public double getDoubleField(ResolvedMember token, Object receiver) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { return field.getDouble(receiver); } finally { release(word); }
    }
    public void setDoubleField(ResolvedMember token, Object receiver, double value) throws IllegalAccessException {
        Field field = field(token);
        int word = admit();
        try { field.setDouble(receiver, value); } finally { release(word); }
    }
    public Object construct(ResolvedMember token, Object[] arguments) throws IllegalAccessException, InvocationTargetException, InstantiationException {
        Member member = bindings.find(token).member;
        if (!(member instanceof Constructor<?>)) throw new IllegalArgumentException("wrong member kind");
        int word = admit();
        try { return ((Constructor<?>) member).newInstance(arguments); } finally { release(word); }
    }
    /** Uncontended path: one read and one CAS of the base word. Returns the admission word to release. */
    private int admit() {
        int value = admission.get();
        if ((value & (CLOSING | INFLATED)) == 0 && admission.compareAndSet(value, value + 1)) return BASE;
        return admitContended();
    }
    private int admitContended() {
        for (;;) {
            int value = admission.get();
            if (value < 0) throw stale();
            if ((value & INFLATED) != 0) return admitCell(cells);
            if (admission.compareAndSet(value, value + 1)) return BASE;
            inflate(); // a failed CAS is observed contention
        }
    }
    /**
     * Counts the call in this thread's cell. The caller has just read the base word open: close closes it before any
     * cell, so this call is linearized at that read (before close) even if its cell CAS lands later, and the cell's
     * own CLOSING bit then tells whether close has already taken that cell's count.
     */
    private int admitCell(AtomicInteger[] table) {
        @SuppressWarnings("deprecation") // threadId() is JDK 19+; getId() is the same value and exists on Android
        int cell = (int) Thread.currentThread().getId() & (CELLS - 1);
        for (;;) {
            AtomicInteger counter = table[(cell + 1) * STRIDE];
            int value = counter.get();
            if (value < 0) throw stale();
            if (counter.compareAndSet(value, value + 1)) return cell + 1;
            cell = (cell + 1) & (CELLS - 1); // collided with another thread: probe the next cell
        }
    }
    /** Under the lock, so close sees either no cells or the final table; a closing scope never inflates. */
    private void inflate() {
        synchronized (lock) {
            // cells is written before INFLATED, so a caller that reads INFLATED also sees the table.
            if (cells == null && state == State.OPEN) { cells = newCells(); admission.getAndAdd(INFLATED); }
        }
    }
    private static AtomicInteger[] newCells() {
        AtomicInteger[] table = new AtomicInteger[(CELLS + 2) * STRIDE];
        for (int i = 0; i < table.length; i++) table[i] = new AtomicInteger();
        return table;
    }
    private static StalePlanException stale() { return new StalePlanException("scope identity or epoch is stale"); }
    private static int cellCount(int processors) { return Math.min(64, Integer.highestOneBit(Math.max(1, processors - 1)) << 1); }
    public void advanceCodeEpoch(String reason) {
        advanceCodeEpochInternal(reason, null);
    }
    /**
     * Advances the code epoch while rebinding installed providers to {@code newIdentity} so provider-backed
     * queries remain active under the new strong code identity.
     */
    public void advanceCodeEpoch(String reason, CodeIdentity newIdentity) {
        if (reason == null || reason.isEmpty()) throw new IllegalArgumentException("invalidation reason");
        Objects.requireNonNull(newIdentity, "codeIdentity");
        if (newIdentity.strength() != CodeIdentity.Strength.STRONG) throw new IllegalArgumentException("provider requires strong code identity");
        advanceCodeEpochInternal(reason, newIdentity.fingerprint());
    }
    private void advanceCodeEpochInternal(String reason, String nextCodeFingerprint) {
        if (reason == null || reason.isEmpty()) throw new IllegalArgumentException("invalidation reason");
        QueryCoordinator<Object, Object> oldCoordinator;
        synchronized (lock) {
            if (state != State.OPEN) throw new StalePlanException("scope closed");
            if (codeEpoch == Long.MAX_VALUE) { identity = newIdentity(); codeEpoch = 0; } else codeEpoch++;
            if (cache != null) cache.clear(); if (recent != null) recent = null; if (memberSlots != null) memberSlots.clear(); bindings = new Bindings(identity, codeEpoch, nextSlot, capacity);
            if (recentTable != null) recentTable = null;
            if (rawCacheMap != null) rawCacheMap.clear();
            if (negativeCacheMap != null) negativeCacheMap.clear();
            if (rawNegativeCacheMap != null) rawNegativeCacheMap.clear();
            if (resolver != null) resolver.retire();
            resolver = null; codeFingerprint = nextCodeFingerprint;
            oldCoordinator = coordinator; coordinator = null;
        }
        if (oldCoordinator != null) oldCoordinator.close();
    }
    public Map<String, Long> diagnostics() {
        synchronized (lock) {
            Map<String, Long> values = new LinkedHashMap<>();
            long cachedQueries = (cache == null ? 0L : (long) cache.size())
                    + (negativeCacheMap == null ? 0L : (long) negativeCacheMap.size())
                    + (rawCacheMap == null ? 0L : (long) rawCacheMap.size())
                    + (rawNegativeCacheMap == null ? 0L : (long) rawNegativeCacheMap.size());
            values.put("cacheHits", cacheHits + (recentHits == null ? 0 : recentHits.sum())); values.put("cachedQueries", cachedQueries); values.put("bindings", (long) bindings.size);
            values.put("schemas", resolver == null ? 0L : (long) resolver.schemaSize()); values.put("parameterReads", resolver == null ? 0L : resolver.parameterReads());
            values.put("candidateChecks", resolver == null ? 0L : resolver.candidateChecks()); values.put("lookups", resolver == null ? 0L : resolver.lookups());
            values.put("inFlight", inFlight());
            return Collections.unmodifiableMap(values);
        }
    }
    /** Sum of all admission words; like LongAdder.sum(), exact when no call starts or ends during the read. */
    private long inFlight() {
        long total = admission.get() & COUNT;
        AtomicInteger[] table = cells;
        if (table != null) for (int cell = 1; cell <= CELLS; cell++) total += table[cell * STRIDE].get() & COUNT;
        return total;
    }
    @Override public void close() {
        ProviderRegistry retired = null;
        QueryCoordinator<Object, Object> previous;
        synchronized (lock) {
            if (state != State.OPEN) return;
            AtomicInteger[] table = cells;
            boolean drained;
            // Linearization point: the base word first, so no call can start after a rejection and still be admitted.
            if (table == null) drained = admission.getAndAdd(CLOSING) == 0;
            else {
                // Published to releasers by the CLOSING read-modify-writes below, which they observe before taking a share.
                table[PENDING].lazySet(CELLS + 2);
                int idle = (admission.getAndAdd(CLOSING) & COUNT) == 0 ? 1 : 0;
                for (int cell = 1; cell <= CELLS; cell++) if (table[cell * STRIDE].getAndAdd(CLOSING) == 0) idle++;
                // With every word idle no releaser can take a share, so close owns the hand-off without touching it.
                drained = idle == CELLS + 1 || table[PENDING].addAndGet(-(idle + 1)) == 0;
            }
            state = State.RETIRING; loader = null; bindings = Bindings.CLOSED; cache = null; if (recent != null) recent = null; memberSlots = null; codeFingerprint = null;
            if (recentTable != null) recentTable = null;
            rawCacheMap = null;
            negativeCacheMap = null;
            rawNegativeCacheMap = null;
            if (resolver != null) resolver.retire();
            previous = coordinator; coordinator = null;
            if (drained) { state = State.CLOSED; retired = providers; providers = null; }
        }
        Throwable coordinatorFailure = null;
        if (previous != null) {
            try { previous.close(); }
            catch (Throwable failure) { coordinatorFailure = failure; }
        }
        if (retired != null) {
            try { closeProviders(retired, true); }
            catch (Throwable failure) {
                if (coordinatorFailure == null) throw rethrow(failure);
                if (failure instanceof Error && !(coordinatorFailure instanceof Error)) {
                    failure.addSuppressed(coordinatorFailure);
                    throw (Error) failure;
                }
                if (failure != coordinatorFailure) coordinatorFailure.addSuppressed(failure);
            }
        }
        if (coordinatorFailure != null) throw rethrow(coordinatorFailure);
    }
    private void release(int word) {
        // Only the release that drains the last admitted work of a word after close sees CLOSING with a zero count.
        int value = word == BASE ? admission.decrementAndGet() : cells[word * STRIDE].decrementAndGet();
        if (value < 0 && (value & COUNT) == 0) drained();
    }
    /**
     * One admission word has drained after close; the last share of the hand-off closes the providers. Cells are
     * never created after close, so this sees the table close saw.
     */
    private void drained() {
        AtomicInteger[] table = cells;
        if (table != null && table[PENDING].decrementAndGet() != 0) return;
        ProviderRegistry retired = null;
        synchronized (lock) {
            if (state == State.RETIRING) {
                state = State.CLOSED; retired = providers; providers = null;
                if (resolver != null) resolver.clear();
            }
        }
        if (retired != null) closeProviders(retired, false);
    }
    private void closeProviders(ProviderRegistry retired, boolean propagate) {
        try { retired.close(); }
        catch (Throwable failure) {
            closeFailureType = failure.getClass().getName();
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            if (propagate || failure instanceof Error) throw rethrow(failure);
        }
    }
    @SuppressWarnings("unchecked") private static <T extends Throwable> RuntimeException rethrow(Throwable failure) throws T { throw (T) failure; }
    private static final class Slot {
        final long number;
        final Member member;
        final MemberDescriptor descriptor;
        Slot(long number, Member member, MemberDescriptor descriptor) { this.number = number; this.member = member; this.descriptor = descriptor; }
    }
    /** Slot numbers stay globally increasing; this epoch's slot {@code base + i} lives at index {@code i}. */
    private static final class Bindings {
        static final Bindings CLOSED = new Bindings(null, 0, 0, 0);
        private static final Slot[] EMPTY = new Slot[0];
        final String identity;
        final long epoch, base;
        private final int capacity;
        // Writers hold the scope lock: element, then table (on growth), then size. Readers read size, then table.
        private volatile Slot[] table = EMPTY;
        volatile int size;
        Bindings(String identity, long epoch, long base, int capacity) { this.identity = identity; this.epoch = epoch; this.base = base; this.capacity = capacity; }
        void append(Slot slot) {
            Slot[] current = table; int count = size;
            if (count == current.length) {
                current = Arrays.copyOf(current, (int) Math.min(capacity, Math.max(8L, 2L * count)));
                current[count] = slot; table = current;
            } else current[count] = slot;
            size = count + 1;
        }
        Slot find(ResolvedMember token) {
            Objects.requireNonNull(token, "member");
            if (identity == null || !identity.equals(token.scopeId()) || epoch != token.codeEpoch()) throw stale();
            long index = token.slot() - base;
            int count = size;
            if (index < 0 || index >= count) throw new StalePlanException("binding no longer exists");
            Slot slot = table[(int) index];
            // A public token is not a security capability, but malformed tokens must not select another slot.
            MemberDescriptor descriptor = token.descriptor();
            if (descriptor != slot.descriptor && !descriptor.equals(slot.descriptor)) throw new StalePlanException("binding descriptor mismatch");
            return slot;
        }
    }
    private static final class Recent {
        final QuerySpec query;
        final ResolutionResult result;
        final LongAdder hits;
        volatile boolean touched;
        Recent(QuerySpec query, ResolutionResult result, LongAdder hits) { this.query = query; this.result = result; this.hits = hits; }
        boolean matches(QuerySpec candidate) { return candidate == query || (candidate.hashCode() == query.hashCode() && candidate.equals(query)); }
    }
    /** Single-flight key for resolveRaw, distinct from the token flight of an equal query. */
    private static final class RawKey {
        final QuerySpec query;
        RawKey(QuerySpec query) { this.query = query; }
        @Override public boolean equals(Object other) { return other instanceof RawKey && query.equals(((RawKey) other).query); }
        @Override public int hashCode() { return ~query.hashCode(); }
    }
    private static final class Context {
        final ClassLoader loader;
        final String codeFingerprint;
        final long epoch;
        final ReflectionResolver resolver;
        final QueryCoordinator<Object, Object> coordinator;
        final ProviderRegistry providers;
        Context(ClassLoader loader, long epoch, ReflectionResolver resolver, QueryCoordinator<Object, Object> coordinator, ProviderRegistry providers, String codeFingerprint) {
            this.loader = loader; this.epoch = epoch; this.resolver = resolver; this.coordinator = coordinator; this.providers = providers; this.codeFingerprint = codeFingerprint;
        }
    }
}
