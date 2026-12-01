package ru.yandex.practicum.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.order.dto.OrderDto;
import ru.yandex.practicum.order.entity.Order;
import ru.yandex.practicum.order.entity.OrderItem;
import ru.yandex.practicum.order.exception.NotFoundException;
import ru.yandex.practicum.order.feign.InventoryClient;
import ru.yandex.practicum.order.feign.ProductClient;
import ru.yandex.practicum.order.mapper.OrderMapper;
import ru.yandex.practicum.order.repository.OrderItemRepository;
import ru.yandex.practicum.order.repository.OrderRepository;

import java.util.Collection;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderServiceImpl implements OrderService {
    private final OrderItemRepository orderItemRepository;
    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;

    @Override
    public List<OrderDto> getAllOrders() {
        return orderMapper.entityListToDtoList(orderRepository.findAll());
    }

    @Transactional
    @Override
    public OrderDto saveOrder(Order order, Collection<OrderItem> orderItems) {
        order = orderRepository.save(order);

        orderItemRepository.saveAll(orderItems);

        return orderMapper.entityToDto(order);
    }

    @Override
    public OrderDto getOrderById(Long id) {
        Order order = orderRepository.findById(id).orElseGet(() -> {
            log.warn("Order not found with id {}", id);
            throw new NotFoundException("Order not found with id " + id);
        });

        return orderMapper.entityToDto(order);
    }

    @Override
    public List<OrderDto> getOrdersByEmail(String email) {
        return orderMapper.entityListToDtoList(orderRepository.findByCustomerEmail(email));
    }
}
