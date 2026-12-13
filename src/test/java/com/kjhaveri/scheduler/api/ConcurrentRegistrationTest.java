package com.kjhaveri.scheduler.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
class ConcurrentRegistrationTest {

    private static final int THREADS = 20;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-25 20 simultaneous registrations of one name give one 201 and 19 409s, and the winner is stored")
    void onlyOneRegistrationWins() throws Exception {
        List<MockHttpServletResponse> responses = registerSimultaneously("t25");

        List<MockHttpServletResponse> created = responses.stream().filter(r -> r.getStatus() == 201).toList();
        assertThat(created).hasSize(1);
        assertThat(responses).filteredOn(r -> r.getStatus() == 409).hasSize(THREADS - 1);

        String stored = mockMvc.perform(get("/workflows/t25")).andReturn().getResponse().getContentAsString();
        assertThat(stored).isEqualTo(created.getFirst().getContentAsString());
    }

    /** Each thread sends a different priority, so the stored definition shows which thread won. */
    private List<MockHttpServletResponse> registerSimultaneously(String workflowName) throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                String body = """
                        {"workflowName": "%s", "steps": [{"stepId": "a", "priority": %d, "maxAttempts": 1}]}
                        """.formatted(workflowName, i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/workflows").contentType(MediaType.APPLICATION_JSON).content(body))
                            .andReturn().getResponse();
                }));
            }
            boolean allReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown(); // before the assertion, so closing the executor never hangs
            assertThat(allReady).isTrue();

            List<MockHttpServletResponse> responses = new ArrayList<>();
            for (Future<MockHttpServletResponse> future : futures) {
                responses.add(future.get(10, TimeUnit.SECONDS));
            }
            return responses;
        }
    }
}
