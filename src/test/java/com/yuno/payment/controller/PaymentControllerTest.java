package com.yuno.payment.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuno.payment.domain.PaymentMethod;
import com.yuno.payment.domain.PaymentStatus;
import com.yuno.payment.domain.ProviderId;
import com.yuno.payment.dto.CreatePaymentRequest;
import com.yuno.payment.dto.PaymentResponse;
import com.yuno.payment.exception.PaymentNotFoundException;
import com.yuno.payment.service.PaymentOrchestrationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentController.class)
@Import(GlobalExceptionHandler.class)
class PaymentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PaymentOrchestrationService paymentOrchestrationService;

    @Test
    void createPaymentReturnsCreatedForSuccessfulPayment() throws Exception {
        PaymentResponse response = new PaymentResponse(
                UUID.randomUUID(),
                "key-12345678",
                new BigDecimal("100.00"),
                "USD",
                PaymentMethod.CARD,
                PaymentStatus.SUCCEEDED,
                ProviderId.PROVIDER_A,
                "PA-1",
                null,
                1,
                false,
                Instant.parse("2026-05-25T00:00:00Z"),
                Instant.parse("2026-05-25T00:00:01Z")
        );

        when(paymentOrchestrationService.createPayment(eq("key-12345678"), any(CreatePaymentRequest.class)))
                .thenReturn(response);

        mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", "key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 100.00,
                                  "currency": "USD",
                                  "paymentMethod": "CARD"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.providerId").value("PROVIDER_A"));
    }

    @Test
    void createPaymentReturnsBadRequestForInvalidPayload() throws Exception {
        mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", "key-12345678")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 0,
                                  "currency": "US",
                                  "paymentMethod": "CARD"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void getPaymentReturnsPaymentDetails() throws Exception {
        UUID paymentId = UUID.randomUUID();
        PaymentResponse response = new PaymentResponse(
                paymentId,
                "key-12345678",
                new BigDecimal("25.00"),
                "INR",
                PaymentMethod.UPI,
                PaymentStatus.SUCCEEDED,
                ProviderId.PROVIDER_B,
                "PB-1",
                null,
                1,
                false,
                Instant.parse("2026-05-25T00:00:00Z"),
                Instant.parse("2026-05-25T00:00:01Z")
        );

        when(paymentOrchestrationService.getPayment(paymentId)).thenReturn(response);

        mockMvc.perform(get("/api/v1/payments/{paymentId}", paymentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(paymentId.toString()))
                .andExpect(jsonPath("$.paymentMethod").value("UPI"));
    }

    @Test
    void getPaymentReturnsNotFoundWhenMissing() throws Exception {
        UUID paymentId = UUID.randomUUID();
        when(paymentOrchestrationService.getPayment(paymentId))
                .thenThrow(new PaymentNotFoundException("Payment not found: " + paymentId));

        mockMvc.perform(get("/api/v1/payments/{paymentId}", paymentId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Payment not found: " + paymentId));
    }
}
