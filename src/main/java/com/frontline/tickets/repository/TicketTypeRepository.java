package com.frontline.tickets.repository;

import com.frontline.tickets.model.TicketType;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicLong;

@Repository
public class TicketTypeRepository {

    private final Map<Long, TicketType> store = new ConcurrentHashMap<>();
    private final Map<Long, Set<Long>> idsByEventId = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public TicketTypeRepository() {
        save(new TicketType(null, 1L, "General admission", new BigDecimal("150.00"), 500));
        save(new TicketType(null, 1L, "Early bird", new BigDecimal("100.00"), 50));
        save(new TicketType(null, 2L, "Conference pass", new BigDecimal("300.00"), 5));
    }

    public List<TicketType> findAll() {
        return store.values().stream().sorted(Comparator.comparing(TicketType::getId)).toList();
    }

    public List<TicketType> findByEventId(Long eventId) {
        return idsByEventId.getOrDefault(eventId, Set.of()).stream()
                .map(store::get)
                .filter(Objects::nonNull)
                .toList();
    }

    public Optional<TicketType> findById(Long id) { return Optional.ofNullable(store.get(id)); }

    public synchronized TicketType save(TicketType t) {
        Long id = t.getId() != null ? t.getId() : sequence.incrementAndGet();
        TicketType saved = new TicketType(id, t.getEventId(), t.getName(), t.getPrice(),
                t.getCapacity());
        TicketType previous = store.put(id, saved);
        if (previous != null) {
            removeFromEventIndex(previous);
        }
        idsByEventId.computeIfAbsent(saved.getEventId(), eventId -> new ConcurrentSkipListSet<>())
                .add(id);
        return saved;
    }

    public synchronized void deleteById(Long id) {
        TicketType removed = store.remove(id);
        if (removed != null) {
            removeFromEventIndex(removed);
        }
    }

    private void removeFromEventIndex(TicketType ticketType) {
        Set<Long> ids = idsByEventId.get(ticketType.getEventId());
        if (ids != null) {
            ids.remove(ticketType.getId());
        }
    }
}
