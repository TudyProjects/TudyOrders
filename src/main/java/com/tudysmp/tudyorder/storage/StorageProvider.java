package com.tudysmp.tudyorder.storage;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface StorageProvider {

    record OrderRecord(
            long id,
            UUID buyerUuid,
            String buyerName,
            String materialName,
            int targetAmount,
            int deliveredAmount,
            double unitPrice,
            double escrowRemaining,
            long createdAt
    ) {
        public int remainingAmount() {
            return Math.max(0, targetAmount - deliveredAmount);
        }
    }

    record DeliveryRecord(
            long id,
            UUID buyerUuid,
            String materialName,
            int amount,
            long createdAt
    ) {}

    void init();

    CompletableFuture<List<OrderRecord>> loadAllOrders();

    CompletableFuture<List<DeliveryRecord>> loadAllDeliveries();

    CompletableFuture<Long> insertOrder(
            UUID buyerUuid,
            String buyerName,
            String materialName,
            int targetAmount,
            double unitPrice,
            double escrowRemaining,
            long createdAt
    );

    CompletableFuture<Void> updateOrderProgress(long orderId, int deliveredAmount, double escrowRemaining);

    CompletableFuture<Void> deleteOrder(long orderId);

    CompletableFuture<Long> insertDelivery(UUID buyerUuid, String materialName, int amount, long createdAt);

    CompletableFuture<Void> deleteDelivery(long deliveryId);

    void close();
}
