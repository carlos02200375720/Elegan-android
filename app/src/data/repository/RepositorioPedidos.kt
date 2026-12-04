package com.example.data.repository

import android.content.Context
import android.os.Build
import com.example.data.error.ApiParsingException
import com.example.data.error.ErrorApi
import com.example.data.error.ResultWrapper
import com.example.data.error.safeApiCall
import com.example.data.model.BankAccountInfo
import com.example.data.model.CashOnDeliveryConfig
import com.example.data.model.Order
import com.example.data.model.toCashOnDeliveryConfig
import com.example.data.remote.ApiAutenticacionMovil
import com.example.data.remote.EleganAuthApi
import com.example.data.remote.MobileSession
import java.util.concurrent.CopyOnWriteArrayList
import retrofit2.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal class RepositorioPedidos(
    private val appContext: Context,
    private val carritoRepo: RepositorioCarrito,
    private val apiProvider: () -> EleganAuthApi = { ApiAutenticacionMovil.service },
    private val tokenProvider: (() -> String?)? = null
) {
    private val ordersList = CopyOnWriteArrayList<Order>()
    private val ordersFlow = MutableStateFlow<List<Order>>(emptyList())
    private val ordersApiErrorFlow = MutableStateFlow<ErrorApi?>(null)
    private var ordersNextCursor: String? = null
    private var ordersHasMore = false

    fun hasMoreOrders(): Boolean = ordersHasMore

    private fun activeBackendToken(): String? {
        if (tokenProvider != null) {
            return tokenProvider.invoke()?.takeIf {
                it.isNotBlank() && !it.startsWith("local_session_")
            }
        }
        if ("robolectric".equals(Build.FINGERPRINT, ignoreCase = true)) return null
        return MobileSession.token(appContext)?.takeIf {
            it.isNotBlank() && !it.startsWith("local_session_")
        }
    }

    internal fun hasBackendSession(): Boolean = activeBackendToken() != null

    fun observeOrders(): Flow<List<Order>> = ordersFlow.asStateFlow()

    fun observeOrdersApiError(): Flow<ErrorApi?> = ordersApiErrorFlow.asStateFlow()

    suspend fun refreshOrdersResult(): ResultWrapper<List<Order>> {
        val token = activeBackendToken() ?: return ResultWrapper.Success(ordersList.toList())
        val result = safeApiCall(
            tag = "EleganOrders",
            operation = "refreshOrders"
        ) {
            val response = apiProvider().getOrders("Bearer $token", limit = 50, cursor = null)
            val remoteOrders = extractOrdersJson(response, optionalUserId(appContext).orEmpty())
            ordersNextCursor = response["nextCursor"] as? String
            ordersHasMore = response["hasMore"] as? Boolean ?: false
            ordersList.clear()
            ordersList.addAll(remoteOrders)
            ordersFlow.value = ordersList.toList()
            remoteOrders
        }
        when (result) {
            is ResultWrapper.Success -> ordersApiErrorFlow.value = null
            is ResultWrapper.Error -> ordersApiErrorFlow.value = result.error
            ResultWrapper.Loading -> Unit
        }
        return result
    }

    suspend fun refreshOrders(): List<Order> =
        refreshOrdersResult().getOrElse { ordersList.toList() }

    suspend fun loadOlderOrders(): List<Order> = withContext(Dispatchers.IO) {
        val token = activeBackendToken() ?: return@withContext ordersList.toList()
        val cursor = ordersNextCursor ?: return@withContext ordersList.toList()
        if (!ordersHasMore) return@withContext ordersList.toList()

        val response = apiProvider().getOrders("Bearer $token", limit = 50, cursor = cursor)
        val olderOrders = extractOrdersJson(response, optionalUserId(appContext).orEmpty())
        val merged = (ordersList.toList() + olderOrders).distinctBy { it.id }
        ordersList.clear()
        ordersList.addAll(merged)
        ordersNextCursor = response["nextCursor"] as? String
        ordersHasMore = response["hasMore"] as? Boolean ?: false
        ordersFlow.value = merged
        ordersApiErrorFlow.value = null
        merged
    }

    suspend fun validateCoupon(code: String, selectedCartItemIds: List<String>): Map<String, Any?> = withContext(Dispatchers.IO) {
        val token = activeBackendToken()
            ?: throw IllegalStateException("Debes iniciar sesión para validar un cupón.")
        try {
            apiProvider().validateCoupon(
                authorization = "Bearer $token",
                request = mapOf("code" to code.trim().uppercase(), "selectedCartItemIds" to selectedCartItemIds)
            )
        } catch (e: HttpException) {
            val errorBody = runCatching { e.response()?.errorBody()?.string() }.getOrNull().orEmpty()
            val message = when {
                errorBody.contains("COUPON_INVALID_OR_INACTIVE", ignoreCase = true) ->
                    "El cupón no existe o está desactivado."
                errorBody.contains("CART_EMPTY", ignoreCase = true) ->
                    "Tu carrito está vacío. Agrega productos antes de aplicar un cupón."
                else -> "No se pudo validar el cupón. Inténtalo de nuevo."
            }
            throw IllegalStateException(message, e)
        }
    }

    suspend fun getCashOnDeliveryConfigResult(): ResultWrapper<CashOnDeliveryConfig> =
        safeApiCall(
            tag = "EleganOrders",
            operation = "getCashOnDeliveryConfig"
        ) {
            apiProvider().getCashOnDeliveryConfig().toCashOnDeliveryConfig()
        }

    suspend fun getCashOnDeliveryConfig(): CashOnDeliveryConfig =
        getCashOnDeliveryConfigResult().getOrThrow()

    suspend fun getBankAccountsResult(): ResultWrapper<List<BankAccountInfo>> {
        val token = activeBackendToken()
            ?: return ResultWrapper.Error(ErrorApi.UnauthorizedError(userMessage = "Debes iniciar sesión."))
        return safeApiCall(
            tag = "EleganOrders",
            operation = "getBankAccounts"
        ) {
            val response = apiProvider().getBankAccounts("Bearer $token")
            val raw = response["items"] as? List<*> ?: emptyList<Any?>()
            raw.mapNotNull { entry ->
                val row = entry as? Map<*, *> ?: return@mapNotNull null
                val id = row["id"]?.toString().orEmpty()
                if (id.isBlank()) return@mapNotNull null
                BankAccountInfo(
                    id = id,
                    bankName = row["bankName"]?.toString().orEmpty(),
                    accountNumber = row["accountNumber"]?.toString().orEmpty(),
                    accountType = row["accountType"]?.toString().orEmpty(),
                    holderName = row["holderName"]?.toString().orEmpty(),
                    holderDocument = row["holderDocument"]?.toString().orEmpty()
                )
            }
        }
    }

    suspend fun getBankAccounts(): List<BankAccountInfo> =
        getBankAccountsResult().getOrThrow()

    suspend fun createPaymentOrder(
        paymentMethod: String, bankAccountId: String, cashOnDeliveryAccepted: Boolean,
        customerName: String, email: String, phone: String, address: String, city: String,
        couponCode: String, selectedCartItemIds: List<String>
    ): String = withContext(Dispatchers.IO) {
        val token = activeBackendToken() ?: throw IllegalStateException("Debes iniciar sesión para realizar tu pedido.")
        val payload = mapOf(
            "paymentMethod" to paymentMethod,
            "bankAccountId" to bankAccountId,
            "cashOnDeliveryAccepted" to cashOnDeliveryAccepted,
            "cashOnDeliveryTermsVersion" to if (cashOnDeliveryAccepted) "2026-11-19" else "",
            "customerName" to customerName.trim(), "email" to email.trim(),
            "phone" to phone.trim(), "address" to address.trim(), "city" to city.trim(),
            "couponCode" to couponCode.trim().uppercase(),
            "selectedCartItemIds" to selectedCartItemIds
        )
        val response = try {
            apiProvider().createPaymentOrder("Bearer $token", payload)
        } catch (e: HttpException) {
            val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
            val errorInfo = parsearCuerpoErrorCrearPedido(body)
            throw ErrorCrearPedidoApi(
                statusCode = e.code(),
                backendDetail = errorInfo.detail,
                cause = e,
                backendMessage = errorInfo.message,
                productName = errorInfo.productName,
                availableStock = errorInfo.availableStock
            )
        }
        val order = response["order"] as? Map<*, *> ?: response
        val id = (order["id"] as? String) ?: (response["id"] as? String)
            ?: throw ApiParsingException(
                message = "El servidor no devolvió el número de pedido.",
                fieldOrContext = "order.id"
            )
        runCatching { carritoRepo.refreshCart() }
        refreshOrders()
        id
    }

    fun clearUserData() {
        ordersList.clear()
        ordersFlow.value = emptyList()
        ordersApiErrorFlow.value = null
        ordersNextCursor = null
        ordersHasMore = false
    }
}
