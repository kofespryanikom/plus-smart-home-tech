package ru.yandex.practicum.order.feign;

import feign.FeignException;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.order.exception.ProductServiceUnavailableException;

@Component
public class ProductClientFallbackFactory implements FallbackFactory<ProductClient> {
    @Override
    public ProductClient create(Throwable cause) {
        return productId -> {
            if (cause instanceof FeignException exception && (exception.status() == 404
                    || exception.status() == 409)) {
                throw exception;
            }

            throw new ProductServiceUnavailableException(cause);
        };
    }
}
