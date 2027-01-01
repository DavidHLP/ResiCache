package io.github.davidhlp.spring.cache.redis.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.davidhlp.spring.cache.redis.config.RedisProCacheProperties;
import io.github.davidhlp.spring.cache.redis.serialization.migration.SerializationMigrationReport;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SerializationMigrationScanTest {

    @Test
    void skipsSidecarAndMissingSourceThenStopsBeforeAnotherScan() {
        var properties = new RedisProCacheProperties();
        var migration = properties.getSerializer().getMigration();
        migration.setMaxKeys(1);
        byte[] sidecar = ("acct:1" + migration.getShadowSuffix()).getBytes(UTF_8);
        byte[] missing = "acct:2".getBytes(UTF_8);
        byte[] source = "acct:3".getBytes(UTF_8);

        @SuppressWarnings("unchecked")
        Cursor<byte[]> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, true, true)
                .thenThrow(new RedisConnectionFailureException("Connection dropped on the next SCAN"));
        when(cursor.next()).thenReturn(sidecar, missing, source);
        var keys = mock(RedisKeyCommands.class);
        when(keys.scan(any(ScanOptions.class))).thenReturn(cursor);
        var strings = mock(RedisStringCommands.class);
        when(strings.get(source)).thenReturn("\"v\"".getBytes(UTF_8));
        var connection = mock(RedisConnection.class);
        when(connection.keyCommands()).thenReturn(keys);
        when(connection.stringCommands()).thenReturn(strings);
        var factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenReturn(connection);
        var engine = new SerializationMigrationEngine(factory, new ObjectMapper(), properties,
                new SecureJacksonSerializerFactory(), new ResolvedMetrics(DisabledMetricsRegistry.INSTANCE));

        assertThat(engine.migrate()).isEqualTo(new SerializationMigrationReport(2, 0, 1, 0, 1, 0));
        verify(cursor).close();
        verify(connection).close();
    }
}
