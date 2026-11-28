package com.fiscora.repository;

import com.fiscora.entity.PaymentOrder;
import com.fiscora.enums.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    // Row lock: if the verify call and the webhook arrive together, one waits for the other,
    // so the account is credited only once.
    @Query(value = "select * from payment_orders where razorpay_order_id = :orderId for update",
            nativeQuery = true)
    Optional<PaymentOrder> lockByRazorpayOrderId(@Param("orderId") String orderId);

    List<PaymentOrder> findByUser_UserIdAndStatusInOrderByCreatedAtDesc(Long userId, Collection<PaymentStatus> statuses);

    long countByAccount_AccountIdAndStatus(Long accountId, PaymentStatus status);

    void deleteByAccount_AccountIdAndStatusNot(Long accountId, PaymentStatus status);
}