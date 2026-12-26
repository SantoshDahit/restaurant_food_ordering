package com.restaurant.api.service;

import com.restaurant.api.constant.OrderStatus;
import com.restaurant.api.constant.PaymentMethod;
import com.restaurant.api.constant.PaymentStatus;
import com.restaurant.api.dto.PaymentDto;
import com.restaurant.api.entity.Orders;
import com.restaurant.api.entity.Payment;
import com.restaurant.api.entity.User;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.gateway.esewa.EsewaCredentials;
import com.restaurant.api.gateway.esewa.EsewaFormData;
import com.restaurant.api.gateway.esewa.EsewaGateway;
import com.restaurant.api.gateway.esewa.EsewaVerification;
import com.restaurant.api.gateway.fonepay.FonepayCredentials;
import com.restaurant.api.gateway.fonepay.FonepayGateway;
import com.restaurant.api.gateway.fonepay.FonepayQr;
import com.restaurant.api.gateway.fonepay.FonepayVerification;
import com.restaurant.api.repository.payment.PaymentRepository;
import com.restaurant.api.security.RestaurantAccessGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class PaymentService {
    private static final int GATEWAY_WINDOW_MINUTES = 10;

    private final RestaurantAccessGuard accessGuard;
    private final PaymentRepository paymentRepository;
    private final OrdersService ordersService;
    private final ReceiptService receiptService;
    private final EsewaGateway esewaGateway;
    private final FonepayGateway fonepayGateway;
    private final RestaurantFonepayService restaurantFonepayService;
    private final RestaurantEsewaService restaurantEsewaService;

    @Transactional(readOnly = true)
    public Payment getByCode(String code) {
        return paymentRepository.findByCode(code)
                .orElseThrow(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public java.util.Optional<Payment> findByOrderCode(String orderCode) {
        return paymentRepository.findCurrentByOrderCode(orderCode);
    }

    @Transactional(readOnly = true)
    public Page<Payment> search(PaymentDto.SearchRequest searchRequest, Pageable pageable) {
        return paymentRepository.search(searchRequest, pageable);
    }

    /**
     * Record a counter payment. This endpoint is public (customers choose "pay
     * at the counter"), so only the restaurant's own staff may record a digital
     * payment, a reference, or a part payment. Everyone else gets a PENDING
     * CASH/POS row for the amount the server says is due.
     */
    @Transactional
    public Payment create(PaymentDto.CreateRequest request) {
        Orders order = ordersService.getByCode(request.orderCode());
        BigDecimal due = requireAmountDue(order);
        boolean staff = accessGuard.canAccess(order.getRestaurantCode());
        boolean counterMethod = request.paymentMethod() == PaymentMethod.CASH
                || request.paymentMethod() == PaymentMethod.POS;
        if (!staff && !counterMethod) {
            throw new ApiException(ErrorCode.PAYMENT_METHOD_NOT_ALLOWED);
        }

        BigDecimal amount = due;
        if (staff && request.amount() != null) {
            if (request.amount().signum() <= 0 || request.amount().compareTo(due) > 0) {
                throw new ApiException(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
            }
            amount = request.amount();
        }

        Payment payment = new Payment(
                order.getRestaurantCode(),
                order.getCode(),
                staff ? accessGuard.currentUser().map(User::getCode).orElse(null) : null,
                request.paymentMethod(),
                amount,
                staff ? request.transactionRef() : null,
                staff ? request.receiptNumber() : null
        );
        // Staff recording a wallet payment attest that it arrived. CASH/POS stay
        // PENDING until the cashier confirms; ESEWA only settles via its gateway.
        if (!counterMethod && request.paymentMethod() != PaymentMethod.ESEWA) {
            payment.complete();
        }
        Payment saved = paymentRepository.save(payment);
        // Issue the immutable receipt now. Idempotent — won't double-issue if retried.
        receiptService.issue(saved, order);
        return saved;
    }

    /** What is still owed on an order: its total minus everything already settled. */
    private BigDecimal amountDue(Orders order) {
        return order.getTotalAmount().subtract(paymentRepository.sumCompletedForOrder(order.getCode()));
    }

    private BigDecimal requireAmountDue(Orders order) {
        if (order.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(ErrorCode.ORDER_CANNOT_BE_MODIFIED);
        }
        BigDecimal due = amountDue(order);
        if (due.signum() <= 0) {
            throw new ApiException(hasCompletedPayment(order.getCode())
                    ? ErrorCode.ORDER_ALREADY_PAID : ErrorCode.INVALID_REQUEST);
        }
        return due;
    }

    /** True once settled payments cover the whole order, not merely when one exists. */
    @Transactional(readOnly = true)
    public boolean isFullyPaid(Orders order) {
        return hasCompletedPayment(order.getCode()) && amountDue(order).signum() <= 0;
    }

    /**
     * True while the customer may be paying at a gateway. The amount was fixed
     * when that payment started, so the bill must not grow underneath it.
     */
    @Transactional(readOnly = true)
    public boolean isGatewayPaymentInProgress(String orderCode) {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(GATEWAY_WINDOW_MINUTES);
        return paymentRepository.findPendingByOrderCode(orderCode).stream()
                .filter(p -> p.getPaymentMethod() == PaymentMethod.ESEWA
                        || p.getPaymentMethod() == PaymentMethod.FONEPAY)
                .anyMatch(p -> p.getCreatedAt() != null && p.getCreatedAt().isAfter(cutoff));
    }

    /**
     * Create a PENDING eSewa payment and hand back the signed form fields the
     * browser submits to eSewa. The payment is completed only once the signed
     * callback is verified in {@link #verifyEsewa}.
     */
    @Transactional
    public PaymentDto.EsewaInitiateResponse initiateEsewa(PaymentDto.EsewaInitiateRequest request) {
        // Amount and merchant both come from the order, never from the client.
        Orders order = ordersService.getByCode(request.orderCode());
        BigDecimal due = requireAmountDue(order);
        EsewaCredentials creds = restaurantEsewaService.getDecrypted(order.getRestaurantCode());

        Payment payment = new Payment(
                order.getRestaurantCode(),
                order.getCode(),
                null,
                PaymentMethod.ESEWA,
                due,
                null,
                null
        );
        Payment saved = paymentRepository.save(payment);

        EsewaFormData form = esewaGateway.initiate(
                creds, saved.getCode(), saved.getAmount(), request.successUrl(), request.failureUrl());
        return new PaymentDto.EsewaInitiateResponse(saved.getCode(), form.formUrl(), form.fields());
    }

    /**
     * Verify an eSewa redirect-back payload and complete the payment.
     * Idempotent: a payment already COMPLETED is returned untouched so a
     * double callback (or a page refresh) is harmless.
     */
    @Transactional
    public Payment verifyEsewa(PaymentDto.EsewaVerifyRequest request) {
        // Read the transaction uuid (= our payment code) from the signed payload
        // without trusting it yet, so we can resolve which restaurant's eSewa
        // credentials to verify the signature with.
        String paymentCode = esewaGateway.peekTransactionUuid(request.data());
        Payment payment = paymentRepository.findByCode(paymentCode)
                .orElseThrow(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND));

        if (payment.getStatus() == PaymentStatus.COMPLETED) {
            return payment;
        }

        EsewaCredentials creds = restaurantEsewaService.getDecrypted(payment.getRestaurantCode());
        EsewaVerification verification = esewaGateway.verify(creds, request.data());
        if (!verification.success()) {
            payment.fail();
            return paymentRepository.save(payment);
        }
        if (payment.getAmount().compareTo(verification.totalAmount()) != 0) {
            throw new ApiException(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
        }

        payment.completeWithRef(verification.transactionCode());
        Payment saved = paymentRepository.save(payment);

        Orders order = ordersService.getByCode(saved.getOrderCode());
        receiptService.issue(saved, order);
        return saved;
    }

    /**
     * Start a Fonepay dynamic-QR payment: create a PENDING FONEPAY payment using
     * the restaurant's own (encrypted) merchant credentials, ask Fonepay for a
     * QR, and return the qrMessage for the frontend to render. The payment code
     * doubles as the PRN (merchant transaction reference).
     */
    @Transactional
    public PaymentDto.FonepayInitiateResponse initiateFonepay(PaymentDto.FonepayInitiateRequest request) {
        Orders order = ordersService.getByCode(request.orderCode());
        // Amount and merchant both come from the order, never from the client.
        BigDecimal due = requireAmountDue(order);
        FonepayCredentials creds = restaurantFonepayService.getDecrypted(order.getRestaurantCode());

        Payment payment = new Payment(
                order.getRestaurantCode(), order.getCode(), null,
                PaymentMethod.FONEPAY, due, null, null);
        Payment saved = paymentRepository.save(payment);

        String prn = saved.getCode();
        FonepayQr qr = fonepayGateway.generateQr(
                creds, due, prn, order.getOrderNumber(), "Order");
        return new PaymentDto.FonepayInitiateResponse(
                saved.getCode(), prn, qr.qrMessage(), qr.websocketUrl(), due);
    }

    /**
     * Reconcile a Fonepay payment by PRN against Fonepay's status API (the tenant
     * is resolved from the stored payment, not from the request). Idempotent;
     * leaves the payment PENDING until Fonepay reports it settled.
     */
    @Transactional
    public Payment verifyFonepay(String prn) {
        Payment payment = getByCode(prn);
        if (payment.getStatus() == PaymentStatus.COMPLETED) {
            return payment;
        }
        FonepayCredentials creds = restaurantFonepayService.getDecrypted(payment.getRestaurantCode());
        FonepayVerification verification = fonepayGateway.verify(creds, prn);
        if (!verification.success()) {
            return payment; // not settled yet — caller keeps polling
        }
        payment.completeWithRef(verification.traceId());
        Payment saved = paymentRepository.save(payment);
        receiptService.issue(saved, ordersService.getByCode(saved.getOrderCode()));
        return saved;
    }

    @Transactional(readOnly = true)
    public boolean hasCompletedPayment(String orderCode) {
        return paymentRepository.hasCompletedForOrder(orderCode);
    }

    /** Mark every still-pending payment for this order as FAILED (e.g. gateway cancel). */
    @Transactional
    public void failPendingPayments(String orderCode) {
        for (Payment p : paymentRepository.findPendingByOrderCode(orderCode)) {
            p.fail();
            paymentRepository.save(p);
        }
    }

    @Transactional
    public Payment updateStatus(String code, PaymentDto.StatusUpdateRequest request) {
        Payment payment = getByCode(code);
        payment.updateStatus(request.status());
        return paymentRepository.save(payment);
    }
}
