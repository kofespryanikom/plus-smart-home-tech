package ru.yandex.practicum.order.service;

import ru.yandex.practicum.order.dto.OrderDto;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;

import java.util.Collection;
import java.util.List;

public interface OrderService {
    List<OrderDto> getAllOrders();

    OrderDto saveOrder(Order order, Collection<OrderItem> orderItems);

    OrderDto getOrderById(Long orderId);

    List<OrderDto> getOrdersByEmail(String email);
}
