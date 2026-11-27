package com.fiscora.repository;

import com.fiscora.entity.PaymentOrder;
import com.fiscora.enums.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    // Row lock: if the verify call and the webhook arrive together, one waits for the other,
    // so the account is credited only once.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentOrder p where p.razorpayOrderId = :orderId")
    Optional<PaymentOrder> lockByRazorpayOrderId(@Param("orderId") String orderId);

    List<PaymentOrder> findByUser_UserIdAndStatusInOrderByCreatedAtDesc(Long userId, Collection<PaymentStatus> statuses);

    long countByAccount_AccountIdAndStatus(Long accountId, PaymentStatus status);

    void deleteByAccount_AccountIdAndStatusNot(Long accountId, PaymentStatus status);
}