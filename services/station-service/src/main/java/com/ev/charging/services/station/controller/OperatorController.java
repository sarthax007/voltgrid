package com.ev.charging.services.station.controller;

import com.ev.charging.services.station.dto.OperatorDto;
import com.ev.charging.services.station.dto.OperatorRequest;
import com.ev.charging.services.station.security.StationUserPrincipal;
import com.ev.charging.services.station.service.StationManagementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/operators")
@RequiredArgsConstructor
public class OperatorController {

    private final StationManagementService managementService;

    @RequestMapping(method = RequestMethod.POST)
    public ResponseEntity<OperatorDto> create(
            @Valid @RequestBody OperatorRequest req,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(managementService.createOperator(req, principal));
    }

    @RequestMapping(method = RequestMethod.GET)
    public List<OperatorDto> list() {
        return managementService.listOperators();
    }

    @RequestMapping(value = "/{operatorId}", method = RequestMethod.GET)
    public OperatorDto getOne(@PathVariable Long operatorId) {
        return managementService.getOperator(operatorId);
    }
}
