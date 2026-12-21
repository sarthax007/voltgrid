package com.ev.charging.services.billing.controller;

import com.ev.charging.services.billing.dto.CalculateInvoiceRequest;
import com.ev.charging.services.billing.dto.InvoiceResponse;
import com.ev.charging.services.billing.service.BillingInvoiceService;
import com.ev.charging.services.billing.service.BillingInvoiceService.InvoiceOperationOutcome;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/billing", "/v1/billing"})
@RequiredArgsConstructor
public class BillingController {

    private final BillingInvoiceService invoiceService;

    @PostMapping("/invoices/calculate")
    public ResponseEntity<InvoiceResponse> calculate(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody CalculateInvoiceRequest request) {
        InvoiceOperationOutcome outcome = invoiceService.calculateOrGetInvoice(request, traceId);
        return ResponseEntity.status(outcome.status()).body(outcome.body());
    }

    @GetMapping("/invoices/{sessionId}")
    public InvoiceResponse getBySession(@PathVariable Long sessionId) {
        return invoiceService.getInvoiceBySession(sessionId);
    }

    @GetMapping(value = "/invoices/{sessionId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> getPdf(@PathVariable Long sessionId) {
        byte[] pdf = invoiceService.getInvoicePdfBySession(sessionId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(
                ContentDisposition.inline().filename("invoice-" + sessionId + ".pdf").build());
        return ResponseEntity.ok().headers(headers).body(pdf);
    }

    @GetMapping("/invoices")
    public List<InvoiceResponse> listByUser(@RequestParam String userId) {
        return invoiceService.listByUser(userId);
    }
}
