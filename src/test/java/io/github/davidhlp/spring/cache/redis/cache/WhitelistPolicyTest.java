package io.github.davidhlp.spring.cache.redis.cache;





import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * WhitelistPolicy 单元测试
 *
 * <p>验证 JSON 侧白名单判断的单一来源:前缀匹配 / java.lang / java.time / java.math /
 * 20 条 java.util 集合枚举 / 拒绝路径。
 */
@DisplayName("WhitelistPolicy Tests")
class WhitelistPolicyTest {

    private final WhitelistPolicy policy =
            new WhitelistPolicy(List.of(WhitelistPolicy.DEFAULT_ALLOWED_PACKAGE_PREFIX));

    @Test
    @DisplayName("allows configured package prefix")
    void isClassNameAllowed_configuredPrefix_allowed() {
        assertThat(policy.isClassNameAllowed(
                "io.github.davidhlp.spring.cache.redis.cache.CachedValue")).isTrue();
    }

    @Test
    @DisplayName("allows java.lang prefix")
    void isClassNameAllowed_javaLang_allowed() {
        assertThat(policy.isClassNameAllowed("java.lang.String")).isTrue();
    }

    @Test
    @DisplayName("allows java.time and java.math prefixes")
    void isClassNameAllowed_javaTimeAndMath_allowed() {
        assertThat(policy.isClassNameAllowed("java.time.LocalDateTime")).isTrue();
        assertThat(policy.isClassNameAllowed("java.math.BigDecimal")).isTrue();
    }

    @Test
    @DisplayName("allows whitelisted java.util collections")
    void isClassNameAllowed_javaUtilWhitelist_allowed() {
        assertThat(policy.isClassNameAllowed("java.util.ArrayList")).isTrue();
        assertThat(policy.isClassNameAllowed("java.util.LinkedHashMap")).isTrue();
        assertThat(policy.isClassNameAllowed("java.util.Collections$UnmodifiableList")).isTrue();
    }

    @Test
    @DisplayName("rejects non-enumerated java.util classes (e.g. concurrent, Date)")
    void isClassNameAllowed_nonWhitelistedJavaUtil_rejected() {
        assertThat(policy.isClassNameAllowed("java.util.concurrent.ConcurrentHashMap")).isFalse();
        assertThat(policy.isClassNameAllowed("java.util.Date")).isFalse();
    }

    @Test
    @DisplayName("rejects unknown package (gadget-chain protection)")
    void isClassNameAllowed_unknownPackage_rejected() {
        assertThat(policy.isClassNameAllowed("com.attacker.MaliciousGadget")).isFalse();
        assertThat(policy.isClassNameAllowed(
                "org.springframework.context.support.ClassPathXmlApplicationContext")).isFalse();
    }

    @Test
    @DisplayName("isClassAllowed delegates to isClassNameAllowed via getName")
    void isClassAllowed_delegatesToClassName() {
        assertThat(policy.isClassAllowed(String.class)).isTrue();
        assertThat(policy.isClassAllowed(java.util.ArrayList.class)).isTrue();
        assertThat(policy.isClassAllowed(java.util.concurrent.ConcurrentHashMap.class)).isFalse();
    }

    @Test
    @DisplayName("isClassAllowed returns false for null")
    void isClassAllowed_null_returnsFalse() {
        assertThat(policy.isClassAllowed(null)).isFalse();
    }

    @Test
    @DisplayName("wildcard '.*' suffix matches any direct class in package")
    void isClassNameAllowed_wildcardSuffix_matchesDirectClass() {
        WhitelistPolicy wildcardPolicy = new WhitelistPolicy(List.of("com.example.*"));
        assertThat(wildcardPolicy.isClassNameAllowed("com.example.Foo")).isTrue();
    }

    @Test
    @DisplayName("wildcard '.*' suffix matches any class in sub-packages")
    void isClassNameAllowed_wildcardSuffix_matchesSubPackage() {
        WhitelistPolicy wildcardPolicy = new WhitelistPolicy(List.of("com.example.*"));
        assertThat(wildcardPolicy.isClassNameAllowed("com.example.sub.Bar")).isTrue();
        assertThat(wildcardPolicy.isClassNameAllowed(
                "com.example.foo.bar.baz.Qux")).isTrue();
    }

    @Test
    @DisplayName("wildcard '.*' suffix does not match unrelated packages")
    void isClassNameAllowed_wildcardSuffix_doesNotMatchUnrelated() {
        WhitelistPolicy wildcardPolicy = new WhitelistPolicy(List.of("com.example.*"));
        assertThat(wildcardPolicy.isClassNameAllowed("com.other.Foo")).isFalse();
        assertThat(wildcardPolicy.isClassNameAllowed("com.exampleX.Foo")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", ".", "*", "a", "a.", "a.*.b", "a.* ", "é", "包", "𐐀",
            ".*", " .*", "..*", "*.*", "a.*", "a..*", "a.*.*", "a.*.b.*", "é.*", "包.*", "𐐀.*"})
    @DisplayName("prefix matching agrees with the original literal and terminal wildcard rules")
    void isClassNameAllowed_matchesOriginalPrefixRules(String prefix) {
        WhitelistPolicy configured = new WhitelistPolicy(List.of(prefix));
        for (String name : List.of("", " ", ".", "*", "a", "A", "a.", "a.*", "a.*.b", "a.* ", "é", "包", "𐐀")) {
            for (String suffix : List.of("", ".", ".Type", ".sub.Type", "X.Type", "$Inner")) {
                String className = name + suffix;
                assertThat(configured.isClassNameAllowed(className))
                        .as("prefix '%s', class name '%s'", prefix, className)
                        .isEqualTo(originalMatchesPrefix(className, prefix));
            }
        }
    }

    private static boolean originalMatchesPrefix(String className, String prefix) {
        if (prefix.endsWith(".*")) {
            String packageOnly = prefix.substring(0, prefix.length() - 2);
            return className.equals(packageOnly) || className.startsWith(packageOnly + ".");
        }
        return className.startsWith(prefix);
    }

    @Test
    @DisplayName("plain literal prefix still works (backward compat with existing configs)")
    void isClassNameAllowed_literalPrefix_stillMatches() {
        // literal prefix 走 String.startsWith,所以 'com.exampleX.Foo' 在 literal
        // 'com.example' 下仍匹配(无 dot 边界);'.*' 通配语义仅作用于以 '.*' 结尾的项。
        WhitelistPolicy literalPolicy = new WhitelistPolicy(List.of("com.example"));
        assertThat(literalPolicy.isClassNameAllowed("com.example.Foo")).isTrue();
        assertThat(literalPolicy.isClassNameAllowed("com.example.sub.Bar")).isTrue();
        assertThat(literalPolicy.isClassNameAllowed("com.other.Foo")).isFalse();
    }
}
