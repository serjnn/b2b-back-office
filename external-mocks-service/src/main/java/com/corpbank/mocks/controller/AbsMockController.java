package com.corpbank.mocks.controller;

import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.mocks.kafka.AbsDealsListener;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/mock/abs")
public class AbsMockController {

    private final AbsDealsListener absDealsListener;

    public AbsMockController(AbsDealsListener absDealsListener) {
        this.absDealsListener = absDealsListener;
    }

    @GetMapping("/received-deals")
    public List<DealClosedEvent> getReceivedDeals() {
        return absDealsListener.getReceivedDeals();
    }

    @DeleteMapping("/received-deals")
    public ResponseEntity<Void> clearReceivedDeals() {
        absDealsListener.clear();
        return ResponseEntity.noContent().build();
    }
}
