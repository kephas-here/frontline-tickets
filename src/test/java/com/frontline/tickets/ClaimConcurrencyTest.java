package com.frontline.tickets;

import com.frontline.tickets.model.ClaimOutcome;
import com.frontline.tickets.repository.ClaimRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ClaimConcurrencyTest {

    private static final int THREAD_COUNT = 20;
    private static final long TIMEOUT_SECONDS = 30;
    private static final String BODY =
            "{\"buyerName\":\"Ama Mensah\",\"buyerEmail\":\"ama@example.com\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ClaimRepository claimRepository;

    @Test
    void shouldIssueExactlyOneTicketWhenManyThreadsSendTheSameKey() throws Exception {
        List<Integer> statuses = runAtTheSameTime(THREAD_COUNT,
                threadNumber -> claimStatus(1L, 1L, "shared-key"));

        assertThat(statuses).containsOnly(200, 201);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(claimRepository.countByTicketTypeIdAndOutcome(1L, ClaimOutcome.ISSUED))
                .isEqualTo(1);
    }

    @Test
    void shouldIssueExactlyOneTicketWhenManyBuyersRaceForTheLastTicket() throws Exception {
        long singleTicketTypeId = createTicketTypeWithCapacityOne();

        List<Integer> statuses = runAtTheSameTime(THREAD_COUNT,
                threadNumber -> claimStatus(1L, singleTicketTypeId, "key-" + threadNumber));

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(THREAD_COUNT - 1);
        assertThat(claimRepository.countByTicketTypeIdAndOutcome(singleTicketTypeId,
                ClaimOutcome.ISSUED)).isEqualTo(1);
    }

    private long createTicketTypeWithCapacityOne() throws Exception {
        String ticketTypeBody = "{\"name\":\"Last seat\",\"price\":10.00,\"capacity\":1}";
        String responseBody = mockMvc.perform(post("/api/events/1/ticket-types")
                        .contentType(MediaType.APPLICATION_JSON).content(ticketTypeBody))
                .andReturn().getResponse().getContentAsString();
        Integer ticketTypeId = JsonPath.read(responseBody, "$.id");
        return ticketTypeId;
    }

    private int claimStatus(long eventId, long ticketTypeId, String idempotencyKey)
            throws Exception {
        String url = "/api/events/" + eventId + "/ticket-types/" + ticketTypeId + "/claims";
        return mockMvc.perform(post(url)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andReturn().getResponse().getStatus();
    }

    // Every thread waits on the start latch, so all requests are released together.
    private List<Integer> runAtTheSameTime(int threadCount, ThreadTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch allThreadsReady = new CountDownLatch(threadCount);
        CountDownLatch startSignal = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int threadNumber = 0; threadNumber < threadCount; threadNumber++) {
                int number = threadNumber;
                Callable<Integer> request = () -> {
                    allThreadsReady.countDown();
                    startSignal.await();
                    return task.run(number);
                };
                futures.add(executor.submit(request));
            }
            allThreadsReady.await();
            startSignal.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface ThreadTask {
        int run(int threadNumber) throws Exception;
    }
}
