package ru.yandex.practicum.order.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.yandex.practicum.order.dto.*;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;
import ru.yandex.practicum.order.entity.OrderStatus;
import ru.yandex.practicum.order.exception.OrderProcessingException;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.mapper.OrderItemMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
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
                OrderStatus.CREATED, null, null, LocalDateTime.now());

        Map<Long, OrderItem> orderItemMap = new HashMap<>();

        BigDecimal totalPrice = new BigDecimal(0);

        for (OrderItemRequest orderItemRequest : createOrderRequest.items()) {
            if (!orderItemMap.containsKey(orderItemRequest.productId())) {
                ProductDto productDto;
                try {
                    productDto = productClient.getProductById(orderItemRequest.productId());
                } catch (FeignException.NotFound exception) {
                    throw new OrderProcessingException("Product with productId: " + orderItemRequest.productId() +
                            " was not found");
                } catch (FeignException exception) {
                    throw new OrderProcessingException("Failed to fetch product with productId: " +
                            orderItemRequest.productId() + " with error: " + exception.getMessage());
                }

                if (!productDto.active()) {
                    throw new OrderProcessingException("Product with productId: " + orderItemRequest.productId() +
                            " is not active");
                }

                OrderItem orderItem = OrderItemMapper.fromRequestToEntity(orderItemRequest, order);
                orderItem.setPrice(productDto.price());
                orderItem.setProductName(productDto.name());

                orderItemMap.put(orderItemRequest.productId(), orderItem);
            } else {
                OrderItem orderItem = orderItemMap.get(orderItemRequest.productId());
                orderItem.setQuantity(orderItem.getQuantity() + orderItemRequest.quantity());
            }

            BigDecimal quantity = new BigDecimal(orderItemRequest.quantity());
            totalPrice = totalPrice.add(orderItemMap.get(orderItemRequest.productId()).getPrice().multiply(quantity));
        }

        order.setTotalPrice(totalPrice);

        for (OrderItem orderItem : orderItemMap.values()) {
            try {
                inventoryClient.reserveStock(new ReserveRequest(orderItem.getProductId(),
                        orderItem.getQuantity()));
            } catch (FeignException.Conflict exception) {
                throw new OrderProcessingException("Failed to reserve stock for product with productId: " +
                        orderItem.getProductId());
            } catch (FeignException.NotFound exception) {
                throw new OrderProcessingException("Product with productId: " + orderItem.getProductId() +
                        " was not found");
            } catch (FeignException exception) {
                throw new OrderProcessingException("Failed to reserve stock for product with productId: " +
                        orderItem.getProductId() + " with error: " + exception.getMessage());
            }
        }

        return orderService.saveOrder(order, orderItemMap.values());
    }
}
