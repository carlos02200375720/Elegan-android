package com.example.data.repository

import com.example.data.model.OrderItem
import com.example.data.model.resolveBackendMediaUrl
import com.example.data.model.parseWholeMoney

internal fun extractOrderItemsFromMap(map: Map<*, *>): List<OrderItem> {
    val rawItems = (map["items"] as? List<*>)
        ?: (map["orderItems"] as? List<*>)
        ?: (map["order_items"] as? List<*>)
        ?: (map["products"] as? List<*>)
        ?: return emptyList()

    return rawItems.mapNotNull { entry ->
        val itemMap = entry as? Map<*, *> ?: return@mapNotNull null
        val nestedProduct = itemMap["product"] as? Map<*, *>
        val nestedShipping = (itemMap["shipping"] as? Map<*, *>)
            ?: (itemMap["shippingMethod"] as? Map<*, *>)
            ?: (itemMap["shipping_method"] as? Map<*, *>)

        val productId = firstOrderString(itemMap, "productId", "product_id", "id", "_id")
            .ifBlank { nestedProduct?.let { firstOrderString(it, "id", "_id") }.orEmpty() }
        val name = firstOrderString(itemMap, "name", "title", "productName", "product_name")
            .ifBlank { nestedProduct?.let { firstOrderString(it, "name", "title") }.orEmpty() }

        val rawImageUrl = firstOrderString(
            itemMap,
            "imageUrl",
            "image_url",
            "image",
            "photoUrl",
            "photo_url",
            "thumbnail",
            "coverImage"
        ).ifBlank {
            nestedProduct?.let {
                firstOrderString(it, "imageUrl", "image_url", "image", "coverImage")
            }.orEmpty()
        }
        val imageUrl = resolveBackendMediaUrl(rawImageUrl)

        val price = firstOrderDouble(
            itemMap,
            "price",
            "unitPrice",
            "unit_price",
            "priceDOP",
            "price_dop"
        ).let { direct ->
            if (direct > 0.0) direct
            else nestedProduct?.let { firstOrderDouble(it, "price", "priceDOP") } ?: 0.0
        }

        val rawQty = itemMap["quantity"] ?: itemMap["qty"]
        val quantity = when (rawQty) {
            is Number -> rawQty.toLong().coerceAtLeast(1L)
            is String -> rawQty.trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1L
            else -> 1L
        }

        val shippingMethodName = firstOrderString(
            itemMap,
            "shippingMethodName",
            "shipping_method_name",
            "shippingName",
            "shipping_name",
            "shippingMethod",
            "shipping_method"
        ).ifBlank {
            nestedShipping?.let { firstOrderString(it, "name", "title", "methodName", "label") }.orEmpty()
        }

        val shippingPrice = firstOrderDouble(
            itemMap,
            "shippingPrice",
            "shipping_price",
            "shippingPriceDOP",
            "shipping_price_dop",
            "shippingCost",
            "shipping_cost"
        ).let { direct ->
            if (direct > 0.0) direct
            else nestedShipping?.let { firstOrderDouble(it, "price", "cost", "amount", "priceDOP") } ?: 0.0
        }

        val shippingDeliveryTime = firstOrderString(
            itemMap,
            "shippingDeliveryTime",
            "shipping_delivery_time",
            "deliveryTime",
            "delivery_time",
            "estimatedDelivery",
            "estimated_delivery"
        ).ifBlank {
            nestedShipping?.let { firstOrderString(it, "deliveryTime", "delivery_time", "estimatedDelivery", "eta") }.orEmpty()
        }

        val shippingOrigin = firstOrderString(
            itemMap,
            "shippingOrigin",
            "shipping_origin",
            "origin"
        ).ifBlank {
            nestedShipping?.let { firstOrderString(it, "origin", "shippingOrigin", "country") }.orEmpty()
        }

        if (name.isBlank() && productId.isBlank()) return@mapNotNull null

        OrderItem(
            productId = productId,
            name = name.ifBlank { "Producto" },
            imageUrl = imageUrl,
            price = price,
            quantity = quantity,
            selectedSize = firstOrderString(itemMap, "selectedSize", "selected_size", "size"),
            selectedColor = firstOrderString(itemMap, "selectedColor", "selected_color", "color"),
            shippingMethodName = shippingMethodName,
            shippingPrice = shippingPrice,
            shippingDeliveryTime = shippingDeliveryTime,
            shippingOrigin = shippingOrigin
        )
    }
}

internal fun firstOrderDouble(map: Map<*, *>, vararg keys: String): Double {
    for (key in keys) {
        val parsed = parseWholeMoney(map[key]) ?: continue
        return parsed
    }
    return 0.0
}

internal fun firstOrderString(map: Map<*, *>, vararg keys: String): String {
    for (key in keys) {
        val v = (map[key] as? String)?.trim()
        if (!v.isNullOrBlank()) return v
    }
    return ""
}


