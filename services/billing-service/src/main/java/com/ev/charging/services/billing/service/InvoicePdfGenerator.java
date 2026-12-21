package com.ev.charging.services.billing.service;

import com.ev.charging.services.billing.model.Invoice;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Generates PDF invoices using Apache PDFBox standard Type 1 fonts so rendering is deterministic
 * on headless Linux CI and Windows without external font dependencies.
 */
@Component
public class InvoicePdfGenerator {

    public byte[] renderPdf(Invoice invoice) {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);

            PDType1Font boldFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDType1Font regularFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 760f;
                cs.beginText();
                cs.setFont(boldFont, 16);
                cs.newLineAtOffset(50f, y);
                cs.showText("VOLTGRID EV CHARGING INVOICE");
                cs.endText();

                y -= 28f;
                List<String> lines = List.of(
                        "Invoice Number: " + invoice.getInvoiceNumber(),
                        "Session ID: " + invoice.getSessionId()
                                + " | Reservation ID: " + invoice.getReservationId(),
                        "Driver User ID: " + invoice.getUserId()
                                + " | Operator ID: " + invoice.getOperatorId(),
                        "Currency: " + invoice.getCurrency(),
                        "------------------------------------------------------------",
                        "Energy Delivered (kWh): " + invoice.getEnergyKwh().toPlainString(),
                        "Saved Unit Price (/kWh): " + invoice.getUnitPricePerKwh().toPlainString(),
                        "Energy Amount: " + invoice.getEnergyAmount().toPlainString(),
                        "Session Connection Fee: " + invoice.getSessionFee().toPlainString(),
                        "Idle Minutes (Total / Free): "
                                + invoice.getIdleMinutes() + " / " + invoice.getFreeIdleMinutes(),
                        "Idle Fee: " + invoice.getIdleFee().toPlainString(),
                        "Subtotal Amount: " + invoice.getSubtotalAmount().toPlainString(),
                        "GST Tax (" + invoice.getGstRate().toPlainString() + "): "
                                + invoice.getTaxAmount().toPlainString(),
                        "Total Payable Amount: " + invoice.getTotalAmount().toPlainString()
                                + " " + invoice.getCurrency(),
                        "------------------------------------------------------------",
                        "Platform Commission Fee: " + invoice.getPlatformFeeAmount().toPlainString(),
                        "Operator Net Share: " + invoice.getOperatorNetAmount().toPlainString(),
                        "Settlement Status: " + invoice.getSettlementStatus());

                for (String line : lines) {
                    cs.beginText();
                    cs.setFont(regularFont, 11);
                    cs.newLineAtOffset(50f, y);
                    cs.showText(line);
                    cs.endText();
                    y -= 20f;
                }
            }

            doc.save(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate PDF for session " + invoice.getSessionId(), ex);
        }
    }
}
