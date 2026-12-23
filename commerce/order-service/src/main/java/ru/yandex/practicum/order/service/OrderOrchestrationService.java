package ru.yandex.practicum.order.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.yandex.practicum.order.dto.*;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;
import ru.yandex.practicum.order.entity.OrderStatus;
import ru.yandex.practicum.order.exception.InventoryServiceUnavailableException;
import ru.yandex.practicum.order.exception.NotFoundException;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.exception.ProductServiceUnavailableException;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.feign.RemoteCallResult;
import ru.yandex.practicum.order.mapper.OrderItemMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderOrchestrationService {
    private final OrderService orderService;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;

    public OrderDto createOrder(CreateOrderRequest createOrderRequest) {
        Order order = new Order(null, createOrderRequest.customerName(), createOrderRequest.customerEmail(),
                null, null, null, LocalDateTime.now());

        int productServiceFailuresCounter = 0;

        Map<Long, OrderItem> orderItemMap = new HashMap<>();

        BigDecimal totalPrice = new BigDecimal(0);

        for (OrderItemRequest orderItemRequest : createOrderRequest.items()) {
            if (!orderItemMap.containsKey(orderItemRequest.productId())) {

                RemoteCallResult<ProductDto> productDtoRemoteCallResult;

                productDtoRemoteCallResult = getProduct(orderItemRequest.productId());

                switch (productDtoRemoteCallResult) {
                    case RemoteCallResult.Success<ProductDto> success -> {
                        if (!success.value().active()) {
                            throw new OrderProcessingException("Product with productId: " +
                                    orderItemRequest.productId() + " is not active");
                        }

                        OrderItem orderItem = OrderItemMapper.fromRequestToEntity(orderItemRequest, order);

                        orderItem.setPrice(success.value().price());
                        orderItem.setProductName(success.value().name());

                        orderItemMap.put(orderItemRequest.productId(), orderItem);
                    }

                    case RemoteCallResult.BusinessFailure<ProductDto> businessFailure -> {
                        productServiceFailuresCounter++;
                        log.warn(businessFailure.message());
                        throw new NotFoundException(businessFailure.message());
                    }

                    case RemoteCallResult.TechnicalFailure<ProductDto> technicalFailure -> {
                        productServiceFailuresCounter++;

                        log.warn(technicalFailure.reason());

                        OrderItem orderItem = OrderItemMapper.fromRequestToEntity(orderItemRequest, order);

                        orderItem.setPrice(new BigDecimal(0));
                        orderItem.setProductName("Product #" + orderItem.getProductId() + " (pending review)");

                        orderItemMap.put(orderItemRequest.productId(), orderItem);
                    }
                }

            } else {
                OrderItem orderItem = orderItemMap.get(orderItemRequest.productId());
                orderItem.setQuantity(orderItem.getQuantity() + orderItemRequest.quantity());
            }


            BigDecimal quantity = new BigDecimal(orderItemRequest.quantity());
            totalPrice = totalPrice.add(orderItemMap.get(orderItemRequest.productId()).getPrice().multiply(quantity));
        }

        if (productServiceFailuresCounter > 0) {
            order.setStatus(OrderStatus.PENDING_CONFIRMATION);
            order.setStatusDetails(OrderStatus.PENDING_CONFIRMATION.name());
        } else {
            order.setStatus(OrderStatus.CONFIRMED);
            order.setStatusDetails(OrderStatus.CONFIRMED.name());
        }

        order.setTotalPrice(totalPrice);

        int inventoryServiceFailuresCounter = 0;
        List<ReserveRequest> reservedItems = new ArrayList<>();
        for (OrderItem orderItem : orderItemMap.values()) {

            ReserveRequest reserveRequest = new ReserveRequest(orderItem.getProductId(), orderItem.getQuantity());

            RemoteCallResult<ReserveResponse> reserveItemRemoteCallResult = reserveOrderItem(reserveRequest,
                    reservedItems);

            switch (reserveItemRemoteCallResult) {
                case RemoteCallResult.Success<ReserveResponse> success -> {
                }

                case RemoteCallResult.BusinessFailure<ReserveResponse> businessFailure -> {
                    log.warn("inventory-service could not found item in inventory with productId = {}",
                            orderItem.getProductId());
                    throw new NotFoundException(businessFailure.message());
                }

                case RemoteCallResult.TechnicalFailure<ReserveResponse> technicalFailure -> {
                    inventoryServiceFailuresCounter++;
                    log.warn(technicalFailure.reason());
                }
            }

            reservedItems.add(reserveRequest);
        }

        if (inventoryServiceFailuresCounter > 0) {
            order.setStatus(OrderStatus.PENDING_CONFIRMATION);
            order.setStatusDetails(OrderStatus.PENDING_CONFIRMATION.name());
        }

        return orderService.saveOrder(order, orderItemMap.values());
    }

    private RemoteCallResult<ProductDto> getProduct(Long productId) {
        try {
            return new RemoteCallResult.Success<>(productClient.getProductById(productId));

        } catch (FeignException.NotFound exception) {
            return new RemoteCallResult.BusinessFailure<>("Product with productId: " + productId + " was not found");

        } catch (ProductServiceUnavailableException exception) {
            return new RemoteCallResult.TechnicalFailure<>("Product service is unavailable for product with " +
                    "productId " + productId);
        }
    }

    private RemoteCallResult<ReserveResponse> reserveOrderItem(ReserveRequest reserveRequest,
                                                               List<ReserveRequest> reservedItems) {
        try {
            ReserveResponse reserveResponse = inventoryClient.reserveStock(reserveRequest);
            reservedItems.add(reserveRequest);

            return new RemoteCallResult.Success<>(reserveResponse);

        } catch (FeignException.Conflict exception) {
            releaseReservedOrderItems(reservedItems);

            return new RemoteCallResult.BusinessFailure<>("Failed to reserve stock for product with productId: " +
                    reserveRequest.productId());

        } catch (FeignException.NotFound exception) {
            releaseReservedOrderItems(reservedItems);

            return new RemoteCallResult.BusinessFailure<>("Inventory item with productId: " +
                    reserveRequest.productId() + " was not found, reservation failed");

        } catch (InventoryServiceUnavailableException exception) {
            releaseReservedOrderItems(reservedItems);

            return new RemoteCallResult.TechnicalFailure<>("Failed to reserve stock for product with " +
                    "productId: " + reserveRequest.productId());
        }
    }

    private void releaseReservedOrderItems(List<ReserveRequest> reservedItems) {
        List<ReserveRequest> successfullyReleasedOrderItems = new ArrayList<>();

        for (ReserveRequest reservedItem : reservedItems) {
            RemoteCallResult<ReserveResponse> releasedInventoryCallResult = releaseReservedOrderItem(reservedItem);

            switch (releasedInventoryCallResult) {
                case RemoteCallResult.Success<ReserveResponse> success ->
                        successfullyReleasedOrderItems.add(reservedItem);

                case RemoteCallResult.BusinessFailure<ReserveResponse> businessFailure ->
                        log.warn(businessFailure.message());

                case RemoteCallResult.TechnicalFailure<ReserveResponse> technicalFailure ->
                        log.warn(technicalFailure.reason());
            }
        }

        reservedItems.removeAll(successfullyReleasedOrderItems);
    }

    private RemoteCallResult<ReserveResponse> releaseReservedOrderItem(ReserveRequest reservedItem) {
        try {
            return new RemoteCallResult.Success<>(inventoryClient.releaseStock(reservedItem));

        } catch (FeignException.Conflict exception) {
            return new RemoteCallResult.BusinessFailure<>("Failed to release stock for product with productId: " +
                    reservedItem.productId());

        } catch (FeignException.NotFound exception) {
            return new RemoteCallResult.BusinessFailure<>("Inventory item with productId: " +
                    reservedItem.productId() + " was not found, release failed");

        } catch (InventoryServiceUnavailableException exception) {
            return new RemoteCallResult.TechnicalFailure<>("Failed to reserve stock for product with " +
                    "productId: " + reservedItem.productId());
        }
    }
}
