package com.frontline.tickets;

import com.frontline.tickets.repository.ClaimRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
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
        List<MockHttpServletResponse> responses = runAtTheSameTime(THREAD_COUNT,
                threadNumber -> claim(1L, 1L, "shared-key"));

        List<Integer> statuses = statusesOf(responses);
        assertThat(statuses).containsOnly(200, 201);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        Set<Integer> claimIds = responses.stream()
                .map(ClaimConcurrencyTest::idIn)
                .collect(Collectors.toSet());
        assertThat(claimIds).hasSize(1);
        assertThat(claimRepository.countIssued(1L)).isEqualTo(1);
    }

    @Test
    void shouldIssueExactlyOneTicketWhenManyBuyersRaceForTheLastTicket() throws Exception {
        long singleTicketTypeId = createTicketTypeWithCapacityOne();

        List<Integer> statuses = statusesOf(runAtTheSameTime(THREAD_COUNT,
                threadNumber -> claim(1L, singleTicketTypeId, "key-" + threadNumber)));

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(THREAD_COUNT - 1);
        assertThat(claimRepository.countIssued(singleTicketTypeId)).isEqualTo(1);
    }

    private long createTicketTypeWithCapacityOne() throws Exception {
        String ticketTypeBody = "{\"name\":\"Last seat\",\"price\":10.00,\"capacity\":1}";
        String responseBody = mockMvc.perform(post("/api/events/1/ticket-types")
                        .contentType(MediaType.APPLICATION_JSON).content(ticketTypeBody))
                .andReturn().getResponse().getContentAsString();
        Integer ticketTypeId = JsonPath.read(responseBody, "$.id");
        return ticketTypeId;
    }

    private static List<Integer> statusesOf(List<MockHttpServletResponse> responses) {
        return responses.stream().map(MockHttpServletResponse::getStatus).toList();
    }

    private static Integer idIn(MockHttpServletResponse response) {
        try {
            return JsonPath.read(response.getContentAsString(), "$.id");
        } catch (UnsupportedEncodingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private MockHttpServletResponse claim(long eventId, long ticketTypeId, String idempotencyKey)
            throws Exception {
        String url = "/api/events/" + eventId + "/ticket-types/" + ticketTypeId + "/claims";
        return mockMvc.perform(post(url)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andReturn().getResponse();
    }

    // Every thread waits on the start latch, so all requests are released together.
    private List<MockHttpServletResponse> runAtTheSameTime(int threadCount, ThreadTask task)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch allThreadsReady = new CountDownLatch(threadCount);
        CountDownLatch startSignal = new CountDownLatch(1);
        try {
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (int threadNumber = 0; threadNumber < threadCount; threadNumber++) {
                int number = threadNumber;
                Callable<MockHttpServletResponse> request = () -> {
                    allThreadsReady.countDown();
                    startSignal.await();
                    return task.run(number);
                };
                futures.add(executor.submit(request));
            }
            allThreadsReady.await();
            startSignal.countDown();
            List<MockHttpServletResponse> responses = new ArrayList<>();
            for (Future<MockHttpServletResponse> future : futures) {
                responses.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return responses;
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    @FunctionalInterface
    private interface ThreadTask {
        MockHttpServletResponse run(int threadNumber) throws Exception;
    }
}
