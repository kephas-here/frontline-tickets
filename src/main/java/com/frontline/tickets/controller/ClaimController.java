package com.frontline.tickets.controller;

import com.frontline.tickets.dto.ClaimRequest;
import com.frontline.tickets.dto.ClaimResponse;
import com.frontline.tickets.dto.ClaimResult;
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
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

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
            description = "Ticket type is sold out, or the key was already used with a different request",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @PostMapping
    public ResponseEntity<ClaimResponse> claim(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                                               @Parameter(description = "Unique per purchase attempt, 1 to 255 characters. Reuse it only to retry.")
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

    @Operation(summary = "Fetch one issued claim")
    @ApiResponse(responseCode = "200", description = "The claim")
    @ApiResponse(responseCode = "404", description = "Event, ticket type or claim not found, or ids do not match",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @GetMapping("/{claimId}")
    public ClaimResponse get(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                             @PathVariable Long claimId) {
        return service.get(eventId, ticketTypeId, claimId);
    }
}
