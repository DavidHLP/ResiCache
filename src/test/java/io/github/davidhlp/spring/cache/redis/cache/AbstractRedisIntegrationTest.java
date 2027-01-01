package io.github.davidhlp.spring.cache.redis.cache;



import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Unified, cross-platform base class for real-Redis integration tests.
 *
 * <p>Uses Testcontainers' NATIVE port forwarding ({@code getHost()} +
 * {@code getFirstMappedPort()}) to reach the containerised Redis. This targets
 * the Docker-managed localhost port forward — <em>not</em> the container bridge
 * IP — so it is unaffected by a DOWN {@code docker0} bridge and resolves
 * identically on Windows / Linux / macOS wherever Docker runs. No host-side
 * {@code socat} binary or WSL2-specific shim is required.
 *
 * <p>Container lifecycle is managed by the JUnit 5 Testcontainers extension:
 * <ul>
 *   <li>Container starts once per test class (static {@code @Container} field)</li>
 *   <li>All tests in the same class share the same container</li>
 *   <li>Container is automatically stopped after all tests complete (Testcontainers
 *       shutdown hooks; Ryuk is disabled, see {@code pom.xml})</li>
 *   <li>Redis connection properties are injected via {@code @DynamicPropertySource}</li>
 * </ul>
 *
 * <p>Subclasses should call
 * {@code redisCacheTemplate.getConnectionFactory().getConnection().flushDb()}
 * in {@code @BeforeEach} for a clean database state between tests.
 *
 * <p>Docker API version negotiation is handled once at session start by
 * {@link DockerApiVersionLauncherSessionListener} (registered via
 * {@code META-INF/services}) — no manual {@code -Dapi.version} flag is needed.
 */
@Testcontainers(disabledWithoutDocker = true)
@Import(TestRedisConfiguration.class)
@SpringBootTest(classes = TestApplication.class)
@ActiveProfiles("integration-test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class AbstractRedisIntegrationTest {

    private static final String REDIS_IMAGE = "redis:7-alpine";
    private static final int REDIS_PORT = 6379;

    @Container
    protected static final GenericContainer<?> REDIS_CONTAINER =
            new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
                    .withExposedPorts(REDIS_PORT)
                    .withCommand("redis-server", "--save", "")
                    .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        // Native Testcontainers port forwarding: Docker maps a random host port
        // (on the daemon host, reachable as localhost) to container port 6379.
        // Works on every platform with Docker — no socat / bridge-IP hack.
        registry.add("spring.data.redis.host", REDIS_CONTAINER::getHost);
        registry.add("spring.data.redis.port",
                () -> REDIS_CONTAINER.getMappedPort(REDIS_PORT));
    }
}
