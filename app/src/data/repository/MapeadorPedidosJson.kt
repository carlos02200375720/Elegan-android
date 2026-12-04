package com.example.data.repository

import com.example.data.model.Order
import com.example.data.model.OrderItem
import com.example.data.model.resolveBackendMediaUrl
import com.example.data.model.parseWholeMoney

internal fun extractCapturedOrderIdJson(response: Map<String, Any?>): String? {
    val nested = (response["order"] as? Map<*, *>)
        ?: (response["item"] as? Map<*, *>)
        ?: (response["data"] as? Map<*, *>)
        ?: response
    return listOf("orderId", "order_id", "id", "_id")
        .firstNotNullOfOrNull { key ->
            (nested[key] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: (response[key] as? String)?.trim()?.takeIf { it.isNotBlank() }
        }
}

internal fun extractOrdersJson(response: Map<String, Any?>, fallbackUserId: String): List<Order> {
    val rawList = (response["items"] as? List<*>)
        ?: (response["orders"] as? List<*>)
        ?: (response["data"] as? List<*>)
        ?: return emptyList()

    return rawList.mapNotNull { entry ->
        val map = entry as? Map<*, *> ?: return@mapNotNull null
        mapOrderFromJsonMap(map, fallbackUserId)
    }
}

private fun extractSingleOrderJson(response: Map<String, Any?>, fallbackUserId: String): Order? {
    val map = (response["order"] as? Map<*, *>)
        ?: (response["item"] as? Map<*, *>)
        ?: (response["data"] as? Map<*, *>)
        ?: return null
    return mapOrderFromJsonMap(map, fallbackUserId)
}

private fun mapOrderFromJsonMap(map: Map<*, *>, fallbackUserId: String): Order? {
    val id = firstOrderString(map, "id", "_id", "orderId", "order_id")
    if (id.isBlank()) return null

    val parsedItems = extractOrderItemsFromMap(map)
    val shippingMap = (map["shipping"] as? Map<*, *>)
        ?: (map["shippingMethod"] as? Map<*, *>)
        ?: (map["shipping_method"] as? Map<*, *>)

    val total = firstOrderDouble(map, "total", "totalDOP", "total_dop", "amount")
    val explicitSubtotal = firstOrderDouble(map, "subtotal", "sub_total", "subtotalDOP", "subtotal_dop")
    val computedSubtotal = parsedItems.sumOf { it.price * it.quantity }
    val subtotal = if (explicitSubtotal > 0.0) explicitSubtotal else computedSubtotal

    val discount = firstOrderDouble(
        map,
        "discount",
        "discountAmount",
        "discount_amount",
        "discountAmountDOP",
        "discount_amount_dop"
    )

    val explicitShippingCost = firstOrderDouble(
        map,
        "shippingCost",
        "shipping_cost",
        "shippingPrice",
        "shipping_price",
        "shippingTotal",
        "shipping_total",
        "shippingCostDOP",
        "shippingPriceDOP",
        "shipping_dop"
    ).let { direct ->
        if (direct > 0.0) direct
        else if (shippingMap != null) firstOrderDouble(shippingMap, "price", "cost", "amount", "priceDOP")
        else 0.0
    }
    val computedItemsShipping = parsedItems.sumOf { it.shippingPrice }
    val shippingCost = if (explicitShippingCost > 0.0) explicitShippingCost else computedItemsShipping

    val shippingMethodName = firstOrderString(
        map,
        "shippingMethodName",
        "shipping_method_name",
        "shippingName",
        "shipping_name",
        "shippingMethod",
        "shipping_method"
    ).ifBlank {
        shippingMap?.let { firstOrderString(it, "name", "title", "methodName", "label") }.orEmpty()
    }.ifBlank {
        parsedItems.map { it.shippingMethodName }.filter { it.isNotBlank() }.distinct().joinToString(" / ")
    }

    val shippingDeliveryTime = firstOrderString(
        map,
        "shippingDeliveryTime",
        "shipping_delivery_time",
        "deliveryTime",
        "delivery_time",
        "estimatedDelivery",
        "estimated_delivery"
    ).ifBlank {
        shippingMap?.let { firstOrderString(it, "deliveryTime", "delivery_time", "estimatedDelivery", "eta") }.orEmpty()
    }.ifBlank {
        parsedItems.map { it.shippingDeliveryTime }.filter { it.isNotBlank() }.distinct().joinToString(" / ")
    }

    val shippingOrigin = firstOrderString(
        map,
        "shippingOrigin",
        "shipping_origin",
        "origin"
    ).ifBlank {
        shippingMap?.let { firstOrderString(it, "origin", "shippingOrigin", "country") }.orEmpty()
    }.ifBlank {
        parsedItems.map { it.shippingOrigin }.filter { it.isNotBlank() }.distinct().joinToString(" / ")
    }

    val rawCount = map["itemCount"] ?: map["item_count"]
    val itemCount = when (rawCount) {
        is Number -> rawCount.toLong().coerceAtLeast(1L)
        is String -> rawCount.trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1L
        else -> parsedItems.sumOf { it.quantity }.takeIf { it > 0L } ?: 1L
    }

    val summary = firstOrderString(map, "itemsSummary", "items_summary").ifBlank {
        parsedItems.joinToString(", ") { item ->
            if (item.name.isNotBlank()) "${item.quantity}x ${item.name}" else ""
        }.trim().trimEnd(',')
    }

    return Order(
        id = id,
        userId = firstOrderString(map, "userId", "user_id").ifBlank { fallbackUserId },
        customerName = firstOrderString(map, "customerName", "customer_name", "name"),
        email = firstOrderString(map, "email"),
        phone = firstOrderString(map, "phone"),
        address = firstOrderString(map, "address"),
        city = firstOrderString(map, "city"),
        paymentMethod = when (firstOrderString(map, "paymentMethod", "payment_method")) {
            "bank_transfer" -> "Transferencia bancaria"
            "cash_on_delivery" -> "Pago contra entrega"
            else -> firstOrderString(map, "paymentMethod", "payment_method").ifBlank { "No especificado" }
        },
        paymentProofUrl = firstOrderString(map, "paymentProofUrl", "payment_proof_url"),
        subtotal = subtotal,
        discount = discount,
        shippingCost = shippingCost,
        shippingMethodName = shippingMethodName,
        shippingDeliveryTime = shippingDeliveryTime,
        shippingOrigin = shippingOrigin,
        total = total,
        itemCount = itemCount,
        status = firstOrderString(map, "status").ifBlank { "confirmado" },
        paymentStatus = firstOrderString(map, "paymentStatus", "payment_status"),
        itemsSummary = summary,
        items = parsedItems,
        createdAt = firstOrderString(map, "createdAt", "created_at").ifBlank { null }
    )
}

