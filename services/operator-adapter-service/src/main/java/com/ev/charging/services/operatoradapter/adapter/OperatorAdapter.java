package com.ev.charging.services.operatoradapter.adapter;

import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.OperatorProtocol;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;

/**
 * Unified Strategy interface translating each operator protocol (OCPP-JSON, REST partner, mock)
 * into canonical VoltGrid commands and telemetry snapshots.
 */
public interface OperatorAdapter {

    String operatorCode();

    OperatorProtocol protocol();

    StartSessionResult startSession(StartSessionCommand command);

    StopSessionResult stopSession(StopSessionCommand command);

    ChargerStatusSnapshot getChargerStatus(String externalChargerId);

    MeterReadingSnapshot fetchMeterReadings(Long sessionId, String externalChargerId);
}
