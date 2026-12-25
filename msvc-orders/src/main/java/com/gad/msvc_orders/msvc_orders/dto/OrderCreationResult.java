package com.gad.msvc_orders.msvc_orders.dto;

import com.gad.msvc_orders.msvc_orders.utils.UtilsMethods;

/** The original HTTP creation result, independent of later changes to the order. */
public record OrderCreationResult(int status, String location, DataResponse body) {
    public static OrderCreationResult created(OrderDTO order) {
        return new OrderCreationResult(201, "api/v1/orders/" + order.uuidOrder(),
                new DataResponse(201, "Order created", order, UtilsMethods.dateTimeNowFormatted(), null));
    }
}
