package com.restaurant.api.service.facade;

import com.restaurant.api.service.PaymentService;
import com.restaurant.api.security.RestaurantAccessGuard;
import com.restaurant.api.annotation.Facade;
import com.restaurant.api.constant.OrderStatus;
import com.restaurant.api.dto.OrderItemDto;
import com.restaurant.api.dto.OrdersDto;
import com.restaurant.api.entity.OrderItem;
import com.restaurant.api.entity.Orders;
import com.restaurant.api.exception.ApiException;
import com.restaurant.api.exception.ErrorCode;
import com.restaurant.api.mapper.OrderItemMapper;
import com.restaurant.api.service.OrderItemService;
import com.restaurant.api.service.OrdersService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Facade
@RequiredArgsConstructor
public class OrderItemFacade {
    private final RestaurantAccessGuard accessGuard;
    private final OrderItemService orderItemService;
    private final OrderItemMapper orderItemMapper;
    private final OrdersService ordersService;
    private final PaymentService paymentService;

    @Transactional
    public OrderItemDto.Response addItem(String orderCode, OrderItemDto.CreateRequest request) {
        // Can't add to a closed order (open-tab additions only while it's live).
        Orders order = ordersService.getByCode(orderCode);
        if (order.getStatus() == OrderStatus.COMPLETED || order.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(ErrorCode.ORDER_CANNOT_BE_MODIFIED);
        }

        // Adding to a settled bill would hand out unpaid food.
        if (paymentService.isFullyPaid(order)) {
            throw new ApiException(ErrorCode.ORDER_ALREADY_PAID);
        }
        // Customers reach this without logging in, so the discount and
        // mid-payment additions are reserved for the restaurant itself.
        if (!accessGuard.canAccess(order.getRestaurantCode())) {
            if (request.discountAmount() != null && request.discountAmount().signum() != 0) {
                throw new ApiException(ErrorCode.ACCESS_DENIED);
            }
            if (paymentService.isGatewayPaymentInProgress(orderCode)) {
                throw new ApiException(ErrorCode.PAYMENT_IN_PROGRESS);
            }
        }
        OrderItem orderItem = orderItemService.create(order, request);
        recalculate(orderCode);

        // A new round added after the kitchen already finished — send it back to
        // CONFIRMED so the new items get cooked and reappear on the kitchen board.
        if (order.getStatus() == OrderStatus.READY || order.getStatus() == OrderStatus.SERVED) {
            ordersService.updateStatus(orderCode, new OrdersDto.StatusUpdateRequest(OrderStatus.CONFIRMED));
        }
        return orderItemMapper.toResponse(orderItem);
    }

    @Transactional
    public OrderItemDto.Response updateItem(String orderCode, String itemCode, OrderItemDto.PatchRequest request) {
        requireItemAccess(orderCode, itemCode);
        OrderItem orderItem = orderItemService.update(itemCode, request);
        recalculate(orderCode);
        return orderItemMapper.toResponse(orderItem);
    }

    @Transactional
    public void removeItem(String orderCode, String itemCode) {
        requireItemAccess(orderCode, itemCode);
        orderItemService.delete(itemCode);
        recalculate(orderCode);
    }

    private void requireItemAccess(String orderCode, String itemCode) {
        accessGuard.requireAccess(ordersService.getByCode(orderCode).getRestaurantCode());
        if (!orderItemService.findByCode(itemCode).getOrderCode().equals(orderCode)) {
            throw new ApiException(ErrorCode.ORDER_ITEM_NOT_FOUND);
        }
    }

    private void recalculate(String orderCode) {
        List<OrderItem> items = orderItemService.findAllByOrderCode(orderCode);
        ordersService.recalculateTotals(orderCode, items);
    }

    @Transactional(readOnly = true)
    public List<OrderItemDto.Response> getItemsByOrder(String orderCode) {
        return orderItemService.findAllByOrderCode(orderCode)
                .stream()
                .map(orderItemMapper::toResponse)
                .collect(Collectors.toList());
    }
}
