package com.frontline.tickets.controller;

import com.frontline.tickets.dto.ClaimRequest;
import com.frontline.tickets.dto.ClaimResponse;
import com.frontline.tickets.service.ClaimResult;
import com.frontline.tickets.service.ClaimService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping("/api/events/{eventId}/ticket-types/{ticketTypeId}/claims")
public class ClaimController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final ClaimService service;

    public ClaimController(ClaimService service) { this.service = service; }

    @PostMapping
    public ResponseEntity<ClaimResponse> claim(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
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

    @GetMapping("/{claimId}")
    public ClaimResponse get(@PathVariable Long eventId, @PathVariable Long ticketTypeId,
                             @PathVariable Long claimId) {
        return service.get(eventId, ticketTypeId, claimId);
    }
}
