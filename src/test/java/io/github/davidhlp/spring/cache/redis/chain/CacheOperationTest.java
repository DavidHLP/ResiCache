package io.github.davidhlp.spring.cache.redis.chain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class CacheOperationTest {

    @ParameterizedTest
    @EnumSource(CacheOperation.class)
    void operationPredicatesMatchHandlerPolicy(CacheOperation operation) {
        boolean write = switch (operation) {
            case PUT, PUT_IF_ABSENT -> true;
            case GET, REMOVE, CLEAN -> false;
        };
        assertThat(operation.isWrite()).isEqualTo(write);
        assertThat(operation.requiresSyncLock()).isEqualTo(write || operation == CacheOperation.GET);
        assertThat(operation.requiresBloomPostProcess()).isEqualTo(write);
    }
}
