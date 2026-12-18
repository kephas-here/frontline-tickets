package com.frontline.tickets;

import com.frontline.tickets.model.ClaimOutcome;
import com.frontline.tickets.repository.ClaimRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Seed data: event 1 has ticket types 1 and 2, event 2 has ticket type 3 (capacity 5).
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ClaimApiTest {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final long EVENT_ID = 2L;
    private static final long TICKET_TYPE_ID = 3L;
    private static final int TICKET_TYPE_CAPACITY = 5;
    private static final String BODY = bodyFor("Ama Mensah", "ama@example.com");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ClaimRepository claimRepository;

    @Test
    void shouldReturn201WithLocationAndBodyWhenClaimingATicket() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location",
                        endsWith("/api/events/2/ticket-types/3/claims/1")))
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.eventId").value(EVENT_ID))
                .andExpect(jsonPath("$.ticketTypeId").value(TICKET_TYPE_ID))
                .andExpect(jsonPath("$.buyerName").value("Ama Mensah"))
                .andExpect(jsonPath("$.buyerEmail").value("ama@example.com"))
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @Test
    void shouldReturn200AndTheSameClaimWhenTheSameRequestIsReplayed() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY).andExpect(status().isCreated());

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    void shouldIssueOnlyOneTicketWhenTheSameRequestIsReplayed() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        assertThat(issuedClaimCount()).isEqualTo(1);
    }

    @Test
    void shouldTreatAReplayWithDifferentCaseAndNameSpacesAsTheSameRequest() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY).andExpect(status().isCreated());

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("  Ama Mensah ", "AMA@Example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    void shouldIssueTwoTicketsWhenDifferentKeysCarryTheSameBody() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY).andExpect(status().isCreated());

        claim(EVENT_ID, TICKET_TYPE_ID, "key-2", BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(2));
    }

    @Test
    void shouldReturn409WhenTheSameKeyIsUsedWithADifferentBody() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY).andExpect(status().isCreated());

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("Kofi Boateng", "kofi@example.com"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("This Idempotency-Key was already used with a different request"));
    }

    @Test
    void shouldReturn409WhenTheSameKeyIsUsedForADifferentTicketType() throws Exception {
        claim(1L, 1L, "key-1", BODY).andExpect(status().isCreated());

        claim(1L, 2L, "key-1", BODY).andExpect(status().isConflict());
    }

    @Test
    void shouldReturn409WhenTheTicketTypeIsSoldOut() throws Exception {
        claimEveryTicketOfTheTicketType();

        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Ticket type 3 is sold out"));
    }

    @Test
    void shouldReturn409AgainWhenASoldOutRequestIsReplayedWithTheSameKey() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY).andExpect(status().isConflict());

        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY).andExpect(status().isConflict());
    }

    @Test
    void shouldRecordTheSoldOutRefusalInTheClaimHistory() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);

        assertThat(claimRepository.findByIdempotencyKey("late-key"))
                .hasValueSatisfying(refusal ->
                        assertThat(refusal.getOutcome()).isEqualTo(ClaimOutcome.SOLD_OUT));
    }

    @Test
    void shouldNotCountASoldOutRefusalAgainstCapacity() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);

        assertThat(issuedClaimCount()).isEqualTo(TICKET_TYPE_CAPACITY);
    }

    @Test
    void shouldReturn200WhenAnIssuedClaimIsReplayedAfterTheTicketTypeSoldOut() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-first", BODY).andExpect(status().isCreated());
        claimTickets(TICKET_TYPE_CAPACITY - 1);

        claim(EVENT_ID, TICKET_TYPE_ID, "key-first", BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    void shouldReturn404ForAnUnknownEvent() throws Exception {
        claim(99L, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Event 99 not found"));
    }

    @Test
    void shouldReturn404ForAnUnknownTicketType() throws Exception {
        claim(EVENT_ID, 99L, "key-1", BODY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Ticket type 99 not found for event 2"));
    }

    @Test
    void shouldReturn404WhenTheTicketTypeBelongsToAnotherEvent() throws Exception {
        claim(1L, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Ticket type 3 not found for event 1"));
    }

    @Test
    void shouldReturn404WhenTheEventWasDeletedButItsTicketTypeRemains() throws Exception {
        mockMvc.perform(delete("/api/events/" + EVENT_ID)).andExpect(status().isNoContent());

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Event 2 not found"));
    }

    @Test
    void shouldReturn400WithFieldDetailWhenTheBuyerNameIsBlank() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("  ", "ama@example.com"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.buyerName").exists());
    }

    @Test
    void shouldReturn400WithFieldDetailWhenTheBuyerEmailIsInvalid() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("Ama Mensah", "not-an-email"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.buyerEmail").exists());
    }

    @Test
    void shouldReturn400WhenTheIdempotencyKeyHeaderIsMissing() throws Exception {
        mockMvc.perform(post(claimsUrl(EVENT_ID, TICKET_TYPE_ID))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing required header: Idempotency-Key"));
    }

    @Test
    void shouldReturn400WhenTheIdempotencyKeyIsBlank() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "   ", BODY).andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturn400WhenTheIdempotencyKeyIsLongerThan255Characters() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "k".repeat(256), BODY).andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturn400WhenTheBuyerNameIsLongerThan100Characters() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("n".repeat(101), "ama@example.com"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.buyerName").exists());
    }

    @Test
    void shouldReturn400WhenTheBuyerEmailIsLongerThan254Characters() throws Exception {
        String tooLongEmail = "a".repeat(250) + "@x.com";

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("Ama Mensah", tooLongEmail))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.buyerEmail").exists());
    }

    @Test
    void shouldAcceptAnIdempotencyKeyOfExactly255Characters() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "k".repeat(255), BODY).andExpect(status().isCreated());
    }

    @Test
    void shouldReturn200WhenGettingAnIssuedClaim() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.buyerEmail").value("ama@example.com"));
    }

    @Test
    void shouldReturn404WhenGettingAClaimThatDoesNotExist() throws Exception {
        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/99"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenGettingAClaimThroughTheWrongTicketType() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        mockMvc.perform(get(claimsUrl(1L, 1L) + "/1")).andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn200WithTheOutcomeWhenGettingAnIssuedClaim() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ISSUED"))
                .andExpect(jsonPath("$.cancelledAt").doesNotExist());
    }

    @Test
    void shouldReturn200WhenGettingASoldOutRefusal() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);

        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/" + claimIdOfKey("late-key")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SOLD_OUT"));
    }

    @Test
    void shouldReturn200AndMarkTheClaimCancelledWhenCancellingAnIssuedClaim() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        cancel(EVENT_ID, TICKET_TYPE_ID, 1L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.outcome").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledAt").exists());
    }

    @Test
    void shouldGiveTheTicketBackWhenAClaimIsCancelled() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY).andExpect(status().isConflict());

        cancel(EVENT_ID, TICKET_TYPE_ID, 1L).andExpect(status().isOk());

        claim(EVENT_ID, TICKET_TYPE_ID, "second-try", BODY).andExpect(status().isCreated());
        assertThat(issuedClaimCount()).isEqualTo(TICKET_TYPE_CAPACITY);
    }

    @Test
    void shouldKeepACancelledClaimInTheHistory() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);
        cancel(EVENT_ID, TICKET_TYPE_ID, 1L);

        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CANCELLED"));
    }

    @Test
    void shouldReturn200AndChangeNothingWhenAClaimIsCancelledTwice() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);
        cancel(EVENT_ID, TICKET_TYPE_ID, 1L);
        Instant firstCancellationTime = claimRepository.findById(1L).orElseThrow().getCancelledAt();

        cancel(EVENT_ID, TICKET_TYPE_ID, 1L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CANCELLED"));

        assertThat(claimRepository.findById(1L).orElseThrow().getCancelledAt())
                .isEqualTo(firstCancellationTime);
    }

    @Test
    void shouldReturn409WhenCancellingASoldOutRefusal() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);

        cancel(EVENT_ID, TICKET_TYPE_ID, claimIdOfKey("late-key"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Claim 6 was a sold-out refusal, so no ticket to cancel"));
    }

    @Test
    void shouldReturn409WhenTheKeyOfACancelledClaimIsReplayed() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);
        cancel(EVENT_ID, TICKET_TYPE_ID, 1L);

        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("Claim 1 was cancelled, use a new Idempotency-Key to claim again"));
        assertThat(issuedClaimCount()).isZero();
    }

    @Test
    void shouldReturn404WhenCancellingAClaimThatDoesNotExist() throws Exception {
        cancel(EVENT_ID, TICKET_TYPE_ID, 99L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Claim 99 not found"));
    }

    @Test
    void shouldReturn404WhenCancellingAClaimThroughTheWrongTicketType() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);

        cancel(1L, 1L, 1L).andExpect(status().isNotFound());
    }

    @Test
    void shouldListEveryClaimOldestFirst() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("Ama Mensah", "ama@example.com"));
        claim(EVENT_ID, TICKET_TYPE_ID, "key-2", bodyFor("Kofi Boateng", "kofi@example.com"));

        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[1].id").value(2));
    }

    @Test
    void shouldReturnAnEmptyListWhenThereAreNoClaims() throws Exception {
        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void shouldIncludeSoldOutRefusalsAndCancelledClaimsInTheList() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);
        cancel(EVENT_ID, TICKET_TYPE_ID, 1L);

        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID))
                .andExpect(jsonPath("$.length()").value(TICKET_TYPE_CAPACITY + 1))
                .andExpect(jsonPath("$[0].outcome").value("CANCELLED"))
                .andExpect(jsonPath("$[5].outcome").value("SOLD_OUT"));
    }

    @Test
    void shouldFilterTheListByOutcome() throws Exception {
        claimEveryTicketOfTheTicketType();
        claim(EVENT_ID, TICKET_TYPE_ID, "late-key", BODY);

        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID).param("outcome", "SOLD_OUT"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].outcome").value("SOLD_OUT"));
    }

    @Test
    void shouldFilterTheListByBuyerEmailIgnoringCase() throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", bodyFor("Ama Mensah", "ama@example.com"));
        claim(EVENT_ID, TICKET_TYPE_ID, "key-2", bodyFor("Kofi Boateng", "kofi@example.com"));

        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID)
                        .param("buyerEmail", "KOFI@Example.com"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].buyerName").value("Kofi Boateng"));
    }

    @Test
    void shouldReturn400WhenTheOutcomeFilterIsUnknown() throws Exception {
        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID).param("outcome", "REFUNDED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'outcome'"));
    }

    @Test
    void shouldReturn400WhenTheClaimIdIsNotANumber() throws Exception {
        mockMvc.perform(get(claimsUrl(EVENT_ID, TICKET_TYPE_ID) + "/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'claimId'"));
    }

    @Test
    void shouldReturn404ForTheClaimsOfADeletedTicketTypeButKeepNothingReachable()
            throws Exception {
        claim(EVENT_ID, TICKET_TYPE_ID, "key-1", BODY);
        mockMvc.perform(delete("/api/events/" + EVENT_ID + "/ticket-types/" + TICKET_TYPE_ID))
                .andExpect(status().isNoContent());

        mockMvc.perform(listClaims(EVENT_ID, TICKET_TYPE_ID))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenListingTheClaimsOfAnUnknownTicketType() throws Exception {
        mockMvc.perform(listClaims(EVENT_ID, 99L)).andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenListingTheClaimsOfAnUnknownEvent() throws Exception {
        mockMvc.perform(listClaims(99L, TICKET_TYPE_ID)).andExpect(status().isNotFound());
    }

    private ResultActions cancel(long eventId, long ticketTypeId, long claimId) throws Exception {
        return mockMvc.perform(post(claimsUrl(eventId, ticketTypeId) + "/" + claimId + "/cancel"));
    }

    private static MockHttpServletRequestBuilder listClaims(long eventId, long ticketTypeId) {
        return get(claimsUrl(eventId, ticketTypeId));
    }

    private long claimIdOfKey(String idempotencyKey) {
        return claimRepository.findByIdempotencyKey(idempotencyKey).orElseThrow().getId();
    }

    private ResultActions claim(long eventId, long ticketTypeId, String idempotencyKey, String body)
            throws Exception {
        return mockMvc.perform(post(claimsUrl(eventId, ticketTypeId))
                .header(IDEMPOTENCY_KEY_HEADER, idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void claimEveryTicketOfTheTicketType() throws Exception {
        claimTickets(TICKET_TYPE_CAPACITY);
    }

    private void claimTickets(int ticketCount) throws Exception {
        for (int buyerNumber = 1; buyerNumber <= ticketCount; buyerNumber++) {
            claim(EVENT_ID, TICKET_TYPE_ID, "fill-" + buyerNumber,
                    bodyFor("Buyer " + buyerNumber, "buyer" + buyerNumber + "@example.com"))
                    .andExpect(status().isCreated());
        }
    }

    private long issuedClaimCount() {
        return claimRepository.countIssued(TICKET_TYPE_ID);
    }

    private static String claimsUrl(long eventId, long ticketTypeId) {
        return "/api/events/" + eventId + "/ticket-types/" + ticketTypeId + "/claims";
    }

    private static String bodyFor(String buyerName, String buyerEmail) {
        return "{\"buyerName\":\"" + buyerName + "\",\"buyerEmail\":\"" + buyerEmail + "\"}";
    }
}
