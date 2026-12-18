package com.frontline.tickets.controller;

import com.frontline.tickets.dto.ClaimRequest;
import com.frontline.tickets.dto.ClaimResponse;
import com.frontline.tickets.dto.ClaimResult;
import com.frontline.tickets.model.ClaimOutcome;
import com.frontline.tickets.service.ClaimService;
import com.frontline.tickets.web.GlobalExceptionHandler.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@Tag(name = "Claims")
@RestController
@RequestMapping("/api/events/{eventId}/ticket-types/{ticketTypeId}/claims")
public class ClaimController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final ClaimService service;

    public ClaimController(ClaimService service) { this.service = service; }

    @Operation(summary = "Claim one ticket of a ticket type",
            description = "Safe to retry: the same Idempotency-Key with the same request never issues a second ticket.")
    @ApiResponse(responseCode = "201", description = "Ticket issued; Location points at the new claim")
    @ApiResponse(responseCode = "200", description = "Replay of an earlier request; the original claim is returned")
    @ApiResponse(responseCode = "400", description = "Invalid body, or missing or invalid Idempotency-Key",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Event or ticket type not found",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409",
            description = "Ticket type is sold out, the key was already used with a different request, "
                    + "or the key belongs to a cancelled claim",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping
    public ResponseEntity<ClaimResponse> claim(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                                               @Parameter(description = "Unique per purchase attempt, 1 to 255 "
                                                       + "characters. Reuse it only to retry.")
                                               @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
                                               @Valid @RequestBody ClaimRequest request) {
        ClaimResult result = service.claimTicket(eventId, ticketTypeId, idempotencyKey, request);
        if (!result.isNewlyIssued()) {
            return ResponseEntity.ok(result.claim());
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(result.claim().id()).toUri();
        return ResponseEntity.created(location).body(result.claim());
    }

    @Operation(summary = "List the claims of a ticket type",
            description = "The claim history, oldest first. It includes sold-out refusals and cancelled claims.")
    @ApiResponse(responseCode = "200", description = "The claims, possibly none")
    @ApiResponse(responseCode = "400", description = "Unknown outcome filter")
    @ApiResponse(responseCode = "404", description = "Event or ticket type not found",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping
    public List<ClaimResponse> list(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                                    @Parameter(description = "Only claims with this outcome")
                                    @RequestParam(required = false) ClaimOutcome outcome,
                                    @Parameter(description = "Only claims of this buyer email, ignoring case")
                                    @RequestParam(required = false) String buyerEmail) {
        return service.list(eventId, ticketTypeId, outcome, buyerEmail);
    }

    @Operation(summary = "Fetch one claim",
            description = "Returns the claim whatever its outcome: issued, cancelled or a sold-out refusal.")
    @ApiResponse(responseCode = "200", description = "The claim")
    @ApiResponse(responseCode = "404", description = "Event, ticket type or claim not found, or ids do not match",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{claimId}")
    public ClaimResponse get(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                             @PathVariable Long claimId) {
        return service.get(eventId, ticketTypeId, claimId);
    }

    @Operation(summary = "Cancel an issued claim and give the ticket back",
            description = "The claim stays in the history as CANCELLED. Cancelling twice is safe.")
    @ApiResponse(responseCode = "200", description = "The cancelled claim")
    @ApiResponse(responseCode = "404", description = "Event, ticket type or claim not found, or ids do not match",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "The claim is a sold-out refusal, so there is no ticket to cancel",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping("/{claimId}/cancel")
    public ClaimResponse cancel(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                                @PathVariable Long claimId) {
        return service.cancel(eventId, ticketTypeId, claimId);
    }
}
