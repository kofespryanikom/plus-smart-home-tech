package ru.yandex.practicum.order.feign;

import feign.FeignException;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.order.dto.ReserveRequest;
import ru.yandex.practicum.order.dto.ReserveResponse;
import ru.yandex.practicum.order.exception.InventoryServiceUnavailableException;

@Component
public class InventoryClientFallbackFactory implements FallbackFactory<InventoryClient> {
    @Override
    public InventoryClient create(Throwable cause) {
        return new InventoryClient() {
            @Override
            public ReserveResponse reserveStock(ReserveRequest request) {
                if (cause instanceof FeignException exception && (exception.status() == 404
                        || exception.status() == 409)) {
                    throw exception;
                }

                throw new InventoryServiceUnavailableException(cause);
            }

            @Override
            public ReserveResponse releaseStock(ReserveRequest request) {
                if (cause instanceof FeignException exception && (exception.status() == 404
                        || exception.status() == 409)) {
                    throw exception;
                }

                throw new InventoryServiceUnavailableException(cause);
            }
        };
    }
}
