package com.supersmart.scanitem.cart;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CartLineRepository extends JpaRepository<CartLine, Long> {

    List<CartLine> findByCartIdOrderByIdAsc(UUID cartId);
}
