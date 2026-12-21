package com.ev.charging.services.operatoradapter.simulator;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "operator-adapter.simulator.scheduler-enabled", havingValue = "true")
@RequiredArgsConstructor
public class SimulatorScheduler {

    private final ChargerSimulatorEngine simulatorEngine;

    @Scheduled(fixedDelayString = "${operator-adapter.simulator.tick-interval-ms:5000}")
    public void tick() {
        simulatorEngine.simulateTick();
    }
}
