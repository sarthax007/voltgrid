package com.ev.charging.services.operatoradapter.adapter;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class OperatorAdapterRegistry {

    private final Map<String, OperatorAdapter> adaptersByCode;

    public OperatorAdapterRegistry(List<OperatorAdapter> adapters) {
        this.adaptersByCode = adapters.stream()
                .collect(Collectors.toUnmodifiableMap(
                        adapter -> adapter.operatorCode().toUpperCase(),
                        Function.identity()));
    }

    public OperatorAdapter getRequired(String operatorCode) {
        if (operatorCode == null || operatorCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "operatorCode is required");
        }
        OperatorAdapter adapter = adaptersByCode.get(operatorCode.trim().toUpperCase());
        if (adapter == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "No adapter registered for operator " + operatorCode);
        }
        return adapter;
    }

    public Collection<OperatorAdapter> allAdapters() {
        return adaptersByCode.values();
    }
}
