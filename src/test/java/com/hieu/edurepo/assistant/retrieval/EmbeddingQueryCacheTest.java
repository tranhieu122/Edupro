package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EmbeddingQueryCacheTest {
    @AfterEach void clearSecurity() { SecurityContextHolder.clearContext(); }

    @Test
    void reusesOnlyValidatedVectorsWithinSameOwnerAndModel() {
        var calls = new AtomicInteger();
        var properties = properties();
        EmbeddingProvider provider = provider(calls, false);
        var service = new EmbeddingService(provider, properties);
        login(10);
        assertThat(service.query(" Java ")).isPresent();
        assertThat(service.query("Java")).isPresent();
        assertThat(calls).hasValue(1);
        login(11);
        service.query("Java");
        assertThat(calls).hasValue(2);
        properties.setEmbeddingModel("another-compatible-model");
        service.query("Java");
        assertThat(calls).hasValue(3);
    }

    @Test
    void invalidVectorsAreNotCachedAndEntriesStayBounded() {
        var calls = new AtomicInteger();
        var properties = properties();
        properties.setEmbeddingQueryCacheMaxEntries(16);
        var service = new EmbeddingService(provider(calls, true), properties);
        login(10);
        assertThat(service.query("bad")).isEmpty();
        assertThat(service.query("bad")).isEmpty();
        assertThat(calls).hasValue(2);
        for (int i = 0; i < 40; i++) service.query("topic " + i);
        assertThat(service.queryCacheSize()).isLessThanOrEqualTo(16);
    }

    @Test
    void changingAuthorityDoesNotReuseThePreviousRoleCacheEntry() {
        var calls = new AtomicInteger();
        var service = new EmbeddingService(provider(calls, false), properties());
        login(10);
        service.query("private topic");
        var principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        service.query("private topic");
        assertThat(calls).hasValue(2);
    }

    @Test
    void concurrentSameOwnerQueriesShareOneProviderCall() throws Exception {
        var calls = new AtomicInteger();
        var service = new EmbeddingService(provider(calls, false), properties());
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> task = () -> {
                login(10);
                return service.query("Spring Security").isPresent();
            };
            var results = workers.invokeAll(List.of(task, task));
            assertThat(results.get(0).get()).isTrue();
            assertThat(results.get(1).get()).isTrue();
        }
        assertThat(calls).hasValue(1);
    }

    private static AssistantProperties properties() {
        var value = new AssistantProperties();
        value.setOpenAiApiKey("test-only");
        value.setEmbeddingDimensions(3);
        return value;
    }

    private static EmbeddingProvider provider(AtomicInteger calls, boolean invalidOnBad) {
        return new EmbeddingProvider() {
            public boolean configured() { return true; }
            public List<float[]> embedDocuments(List<Input> inputs) { return List.of(); }
            public float[] embedQuery(String query) {
                calls.incrementAndGet();
                if (invalidOnBad && query.equals("bad")) return new float[] { 0, 0, 0 };
                return new float[] { 1, 0, 0 };
            }
        };
    }

    private static void login(long id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        CustomUserPrincipal principal = CustomUserPrincipal.from(user);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
