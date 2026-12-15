package com.kjhaveri.scheduler.api;

import com.kjhaveri.scheduler.application.DispatchService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Claim from any run (spec §2.8). */
@RestController
class DispatchController {

    private final DispatchService dispatchService;

    DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    /** 200 with the claimed steps in the order claimed, possibly {@code []}. Never 404. */
    @PostMapping("/claims")
    List<DispatchedStepResponse> claim(@RequestBody ClaimRequest request) {
        return dispatchService.claim(request.workerId(), request.maxCount()).stream()
                .map(DispatchedStepResponse::from)
                .toList();
    }
}
