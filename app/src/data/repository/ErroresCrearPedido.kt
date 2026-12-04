package com.example.data.repository

import org.json.JSONObject

internal data class DetalleErrorCrearPedido(
    val detail: String?,
    val message: String? = null,
    val productName: String? = null,
    val availableStock: Int? = null
)

internal fun parsearCuerpoErrorCrearPedido(rawBody: String?): DetalleErrorCrearPedido {
    val clean = rawBody?.trim().orEmpty()
    if (clean.isEmpty()) return DetalleErrorCrearPedido(detail = null)

    if (clean.startsWith("{")) {
        val parsed = runCatching { JSONObject(clean) }.getOrNull()
        if (parsed != null) {
            val nestedDetailObj = parsed.optJSONObject("detail")
            val detailString = nestedDetailObj?.let { obj ->
                firstNonBlankJsonString(obj, "code", "detail", "error")
            } ?: firstNonBlankJsonString(parsed, "detail", "code", "error")
            val message = nestedDetailObj?.let { obj ->
                firstNonBlankJsonString(obj, "message")
            } ?: firstNonBlankJsonString(parsed, "message")
            val productName = nestedDetailObj?.let { obj ->
                firstNonBlankJsonString(obj, "productName", "product_name", "name")
            } ?: firstNonBlankJsonString(parsed, "productName", "product_name", "name")
            val availableStock = nestedDetailObj?.let { obj ->
                firstNonNegativeJsonInt(obj, "availableStock", "available_stock", "available", "stock")
            } ?: firstNonNegativeJsonInt(parsed, "availableStock", "available_stock", "available", "stock")

            return DetalleErrorCrearPedido(
                detail = detailString,
                message = message,
                productName = productName,
                availableStock = availableStock
            )
        }
    }
    return DetalleErrorCrearPedido(detail = clean.take(240))
}

private fun firstNonBlankJsonString(json: JSONObject, vararg keys: String): String? {
    for (key in keys) {
        if (!json.has(key) || json.isNull(key)) continue
        val raw = json.opt(key) as? String ?: continue
        val trimmed = raw.trim()
        if (trimmed.isNotBlank()) return trimmed
    }
    return null
}

private fun firstNonNegativeJsonInt(json: JSONObject, vararg keys: String): Int? {
    for (key in keys) {
        if (!json.has(key) || json.isNull(key)) continue
        val parsed = when (val raw = json.opt(key)) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
        if (parsed != null && parsed >= 0) return parsed
    }
    return null
}

private fun construirMensajeErrorCrearPedido(
    statusCode: Int,
    backendDetail: String?,
    backendMessage: String?,
    productName: String?,
    availableStock: Int?
): String {
    val code = backendDetail?.trim()?.uppercase().orEmpty()
    val cleanProduct = productName?.trim()?.takeIf { it.isNotBlank() }

    return when {
        code == "INSUFFICIENT_STOCK" || code.contains("INSUFFICIENT_STOCK") -> when {
            cleanProduct != null && availableStock != null -> when {
                availableStock <= 0 ->
                    "No hay unidades disponibles de \"$cleanProduct\". Actualiza tu carrito e inténtalo de nuevo."
                availableStock == 1 ->
                    "Solo queda 1 unidad disponible de \"$cleanProduct\". Ajusta la cantidad en tu carrito e inténtalo de nuevo."
                else ->
                    "Solo quedan $availableStock unidades disponibles de \"$cleanProduct\". Ajusta la cantidad en tu carrito e inténtalo de nuevo."
            }
            availableStock != null -> when {
                availableStock <= 0 ->
                    "Uno de los productos seleccionados se quedó sin inventario. Actualiza tu carrito e inténtalo de nuevo."
                availableStock == 1 ->
                    "Solo queda 1 unidad disponible para uno de los productos seleccionados. Reduce la cantidad en tu carrito e inténtalo de nuevo."
                else ->
                    "Solo quedan $availableStock unidades disponibles para uno de los productos seleccionados. Reduce la cantidad en tu carrito e inténtalo de nuevo."
            }
            cleanProduct != null ->
                "No hay suficiente inventario disponible de \"$cleanProduct\" para la cantidad seleccionada. Reduce la cantidad en tu carrito e inténtalo de nuevo."
            else ->
                "No hay suficiente inventario disponible para la cantidad seleccionada. Reduce la cantidad en tu carrito e inténtalo de nuevo."
        }
        code == "OUT_OF_STOCK" || code == "PRODUCT_OUT_OF_STOCK" ->
            "Uno de los productos seleccionados está agotado. Actualiza tu carrito antes de continuar."
        code == "PRODUCT_UNAVAILABLE" || code == "PRODUCT_NOT_FOUND" ->
            "Uno de los productos seleccionados ya no está disponible. Actualiza tu carrito e inténtalo de nuevo."
        code == "CART_EMPTY" ->
            "Tu carrito está vacío en el servidor. Vuelve al carrito, actualízalo y vuelve a intentar."
        code == "DELIVERY_FIELDS_REQUIRED" ->
            "Faltan datos de entrega. Revisa tu nombre, teléfono, dirección y ciudad."
        code == "INVALID_PAYMENT_METHOD" ->
            "El método de pago no es válido. Actualiza la aplicación e inténtalo otra vez."
        code == "BANK_ACCOUNT_UNAVAILABLE" ->
            "La cuenta bancaria seleccionada ya no está disponible. Recarga las cuentas bancarias."
        code == "COD_DISABLED" ->
            "El pago contra entrega fue desactivado por la tienda. Selecciona otro método de pago."
        code == "COD_PRODUCT_NOT_ALLOWED" ->
            "Uno de los productos seleccionados no permite pago contra entrega. Selecciona transferencia bancaria."
        code == "CART_ITEMS_CHANGED" ->
            "El carrito cambió. Actualiza los productos seleccionados e inténtalo de nuevo."
        code == "CART_ITEMS_SELECTION_REQUIRED" ->
            "Selecciona al menos un producto antes de confirmar el pedido."
        code == "COUPON_INVALID_OR_INACTIVE" ->
            "El cupón aplicado no existe o ya no está activo. Quítalo o prueba con otro cupón."
        code == "COUPON_USAGE_LIMIT_REACHED" || code == "COUPON_EXPIRED" ->
            "El cupón aplicado ya expiró o alcanzó su límite de uso."
        !backendMessage.isNullOrBlank() ->
            backendMessage
        statusCode == 401 ->
            "Tu sesión expiró. Inicia sesión nuevamente para confirmar tu pedido."
        statusCode == 409 ->
            "No se pudo completar el pedido porque cambió el inventario o el estado de tu carrito. Revisa tu carrito e inténtalo de nuevo."
        else ->
            "El servidor rechazó el pedido (HTTP $statusCode: ${backendDetail ?: "sin detalle"})."
    }
}

private val CODIGOS_REFRESCAR_CARRITO = setOf(
    "INSUFFICIENT_STOCK",
    "OUT_OF_STOCK",
    "PRODUCT_OUT_OF_STOCK",
    "PRODUCT_UNAVAILABLE",
    "PRODUCT_NOT_FOUND",
    "CART_ITEMS_CHANGED",
    "CART_EMPTY"
)

internal class ErrorCrearPedidoApi(
    val statusCode: Int,
    val backendDetail: String?,
    cause: Throwable,
    val backendMessage: String? = null,
    val productName: String? = null,
    val availableStock: Int? = null
) : IllegalStateException(
    construirMensajeErrorCrearPedido(
        statusCode = statusCode,
        backendDetail = backendDetail,
        backendMessage = backendMessage,
        productName = productName,
        availableStock = availableStock
    ),
    cause
) {
    val codigoNormalizado: String = backendDetail?.trim()?.uppercase().orEmpty()

    val esErrorNegocioValidacion: Boolean
        get() = statusCode in 400..499 && statusCode != 401 && statusCode != 403

    val requiereRefrescarCarrito: Boolean
        get() = codigoNormalizado in CODIGOS_REFRESCAR_CARRITO ||
            codigoNormalizado.contains("STOCK") ||
            codigoNormalizado.contains("CART_")
}
