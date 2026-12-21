package com.ev.charging.services.operatoradapter.adapter;

import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.OperatorProtocol;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;
import com.ev.charging.services.operatoradapter.simulator.ChargerSimulatorEngine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * REST partner CPO adapter profile translating partner REST payloads into canonical VoltGrid models.
 */
@Component
@RequiredArgsConstructor
public class RestPartnerCpoAdapter implements OperatorAdapter {

    private final ChargerSimulatorEngine simulatorEngine;

    @Override
    public String operatorCode() {
        return ChargerSimulatorEngine.OPERATOR_REST_B;
    }

    @Override
    public OperatorProtocol protocol() {
        return OperatorProtocol.REST_PARTNER;
    }

    @Override
    public StartSessionResult startSession(StartSessionCommand command) {
        return simulatorEngine.executeStartSession(operatorCode(), protocol(), command);
    }

    @Override
    public StopSessionResult stopSession(StopSessionCommand command) {
        return simulatorEngine.executeStopSession(operatorCode(), protocol(), command);
    }

    @Override
    public ChargerStatusSnapshot getChargerStatus(String externalChargerId) {
        return simulatorEngine.queryChargerStatus(operatorCode(), protocol(), externalChargerId);
    }

    @Override
    public MeterReadingSnapshot fetchMeterReadings(Long sessionId, String externalChargerId) {
        return simulatorEngine.sampleMeterReading(
                operatorCode(), sessionId, externalChargerId, 15, true, "meter-poll-" + sessionId);
    }
}
