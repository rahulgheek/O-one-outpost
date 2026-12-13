package com.aegis.arena_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.support.SystemEnvironmentPropertySourceEnvironmentPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.support.SpringFactoriesLoader;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnquotedEnvironmentPostProcessorTest {

    private static final SpringApplication APPLICATION = new SpringApplication();

    @Test
    void unquotesNumbersBooleansStringsAndPlaceholders() {
        ConfigurableEnvironment environment = environmentWith(
                Map.of(
                        "ARENA_TEST_COUNT", "\"7\"",
                        "ARENA_TEST_FLAG", "\"false\"",
                        "ARENA_MONGO_URI", "'mongodb+srv://user:pass@cluster/db'",
                        "SANDBOX_URL", "\"https://sandbox.example.com/api/sandbox/execute\""),
                Map.of());

        process(environment);

        assertEquals("7", environment.getProperty("ARENA_TEST_COUNT"));
        // Relaxed environment-name lookup must survive the wrapping.
        assertEquals("7", environment.getProperty("arena.test.count"));
        assertEquals("false", environment.getProperty("ARENA_TEST_FLAG"));
        assertEquals("mongodb+srv://user:pass@cluster/db", environment.getProperty("ARENA_MONGO_URI"));
        assertEquals("https://sandbox.example.com/api/sandbox/execute", environment.getProperty("SANDBOX_URL"));
        // This is exactly how application.yaml resolves ARENA_MONGO_URI.
        assertEquals("mongodb+srv://user:pass@cluster/db",
                environment.resolvePlaceholders("${ARENA_MONGO_URI:}"));
        assertEquals(7,
                Binder.get(environment)
                        .bind("arena.test.count", Bindable.of(Integer.class))
                        .get()
                        .intValue());
    }

    @Test
    void normalizesSystemPropertiesAndPreservesTheirPrecedence() {
        ConfigurableEnvironment environment = environmentWith(
                Map.of(
                        "MY_QUOTED_VALUE", "\"from-environment\"",
                        "ARENA_TEST_FLAG", "\"false\""),
                Map.of(
                        "my.quoted.value", "\"from-properties\"",
                        "arena.test.flag", "\"true\""));

        process(environment);

        assertEquals("from-properties", environment.getProperty("my.quoted.value"));
        assertEquals("from-environment", environment.getProperty("MY_QUOTED_VALUE"));
        assertEquals("true", environment.getProperty("arena.test.flag"));
        assertEquals("false", environment.getProperty("ARENA_TEST_FLAG"));
    }

    @Test
    void trimsValuesButLeavesUnmatchedQuotesAlone() {
        ConfigurableEnvironment environment = environmentWith(
                Map.of(
                        "SPACED", "  256  ",
                        "EMPTY", "\"\"",
                        "LEADING_QUOTE", "\"false",
                        "TRAILING_QUOTE", "false'",
                        "EMBEDDED_QUOTE", "a\"b"),
                Map.of());

        process(environment);

        assertEquals("256", environment.getProperty("SPACED"));
        assertEquals("", environment.getProperty("EMPTY"));
        assertEquals("\"false", environment.getProperty("LEADING_QUOTE"));
        assertEquals("false'", environment.getProperty("TRAILING_QUOTE"));
        assertEquals("a\"b", environment.getProperty("EMBEDDED_QUOTE"));
    }

    @Test
    void isIdempotentAndDoesNotRewrapTheSource() {
        ConfigurableEnvironment environment = environmentWith(
                Map.of("ARENA_TEST_COUNT", "\"7\""), Map.of());

        process(environment);
        PropertySource<?> firstSource = environment.getPropertySources().get("systemEnvironment");
        process(environment);

        assertSame(firstSource, environment.getPropertySources().get("systemEnvironment"));
        assertEquals("7", environment.getProperty("ARENA_TEST_COUNT"));
    }

    @Test
    void leavesNonHostPropertySourcesUntouched() {
        ConfigurableEnvironment environment = environmentWith(Map.of(), Map.of());
        environment.getPropertySources().addFirst(
                new MapPropertySource("testProperties", Map.of("quoted", "\"keep\"")));

        process(environment);

        assertEquals("\"keep\"", environment.getProperty("quoted"));
    }

    @Test
    @SuppressWarnings("deprecation")
    void isRegisteredAfterBootsEnvironmentWrapperAndBeforeConfigData() {
        List<String> registered = SpringFactoriesLoader.loadFactoryNames(
                EnvironmentPostProcessor.class, getClass().getClassLoader());

        assertTrue(registered.contains(UnquotedEnvironmentPostProcessor.class.getName()),
                () -> "spring.factories did not register the post-processor: " + registered);

        int order = new UnquotedEnvironmentPostProcessor().getOrder();
        assertTrue(order > SystemEnvironmentPropertySourceEnvironmentPostProcessor.DEFAULT_ORDER,
                "must run after Boot replaced systemEnvironment");
        assertTrue(order < ConfigDataEnvironmentPostProcessor.ORDER,
                "must run before profiles, imports and config data are processed");
    }

    @Test
    void quotedSystemPropertiesBindDuringARealApplicationStartup() {
        String previousFlag = System.getProperty("arena.test.flag");
        String previousCount = System.getProperty("arena.test.count");
        System.setProperty("arena.test.flag", "\"true\"");
        System.setProperty("arena.test.count", "\"7\"");
        try {
            SpringApplication application = new SpringApplication(StartupTestConfiguration.class);
            application.setWebApplicationType(WebApplicationType.NONE);
            application.setBannerMode(Banner.Mode.OFF);
            application.setLogStartupInfo(false);

            try (ConfigurableApplicationContext context = application.run()) {
                TestProperties properties = context.getBean(TestProperties.class);

                assertTrue(properties.isFlag());
                assertEquals(7, properties.getCount());
            }
        } finally {
            restoreProperty("arena.test.flag", previousFlag);
            restoreProperty("arena.test.count", previousCount);
        }
    }

    private static ConfigurableEnvironment environmentWith(Map<String, String> environment,
                                                           Map<String, String> systemProperties) {
        ConfigurableEnvironment result = new StandardEnvironment();
        result.getPropertySources().replace("systemEnvironment",
                new SystemEnvironmentPropertySource("systemEnvironment", new LinkedHashMap<>(environment)));
        result.getPropertySources().replace("systemProperties",
                new MapPropertySource("systemProperties", new LinkedHashMap<>(systemProperties)));
        return result;
    }

    private static void process(ConfigurableEnvironment environment) {
        new UnquotedEnvironmentPostProcessor().postProcessEnvironment(environment, APPLICATION);
    }

    private static void restoreProperty(String name, String previousValue) {
        if (previousValue == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, previousValue);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TestProperties.class)
    static class StartupTestConfiguration {
    }

    @ConfigurationProperties("arena.test")
    public static class TestProperties {

        private boolean flag;
        private int count;

        public boolean isFlag() {
            return flag;
        }

        public void setFlag(boolean flag) {
            this.flag = flag;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }
}
