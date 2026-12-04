package com.example

import com.example.data.error.ApiParsingException
import com.example.data.error.ApiResultException
import com.example.data.error.ErrorApi
import com.example.data.error.MapeadorErroresApi
import com.example.data.error.ResultWrapper
import com.example.data.error.safeApiCall
import com.example.data.repository.RepositorioAnuncios
import com.example.data.repository.RepositorioCarrito
import com.example.data.repository.RepositorioCatalogo
import com.example.data.repository.RepositorioCategorias
import com.example.data.repository.ErrorCrearPedidoApi
import com.example.data.repository.RepositorioPedidos
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasResultWrapperErroresTest {

    private fun httpError(code: Int, body: String): HttpException {
        val responseBody = body.toResponseBody("application/json".toMediaType())
        return HttpException(Response.error<Map<String, Any?>>(code, responseBody))
    }

    @Test
    fun `MapeadorErroresApi clasifica red, timeout, servidor, cliente, auth, parsing y desconocido`() {
        val netError = MapeadorErroresApi.mapear(IOException("Unable to resolve host"))
        assertTrue(netError is ErrorApi.NetworkError)
        assertFalse((netError as ErrorApi.NetworkError).isTimeout)
        assertTrue(netError.isRetryable)
        assertEquals("network", netError.errorCategory)

        val timeoutError = MapeadorErroresApi.mapear(SocketTimeoutException("Read timed out"))
        assertTrue(timeoutError is ErrorApi.NetworkError)
        assertTrue((timeoutError as ErrorApi.NetworkError).isTimeout)
        assertEquals(ErrorApi.DEFAULT_TIMEOUT_MESSAGE, timeoutError.userMessage)

        val serverError = MapeadorErroresApi.mapear(httpError(503, """{"code":"SERVICE_DOWN","message":"Mantenimiento"}"""))
        assertTrue(serverError is ErrorApi.ServerError)
        assertEquals(503, (serverError as ErrorApi.ServerError).httpCode)
        assertEquals("SERVICE_DOWN", serverError.backendCode)
        assertTrue(serverError.isRetryable)
        assertEquals("server", serverError.errorCategory)

        val client422 = MapeadorErroresApi.mapear(httpError(422, """{"detail":"INVALID_FIELD"}"""))
        assertTrue(client422 is ErrorApi.ClientError)
        assertEquals(422, (client422 as ErrorApi.ClientError).httpCode)
        assertEquals("INVALID_FIELD", client422.backendCode)
        assertFalse(client422.isRetryable)

        val client429 = MapeadorErroresApi.mapear(httpError(429, """{"detail":"RATE_LIMITED"}"""))
        assertTrue(client429 is ErrorApi.ClientError)
        assertTrue(client429.isRetryable)

        val auth401 = MapeadorErroresApi.mapear(httpError(401, """{"detail":"TOKEN_EXPIRED"}"""))
        assertTrue(auth401 is ErrorApi.UnauthorizedError)
        assertFalse(auth401.isRetryable)
        assertEquals("unauthorized", auth401.errorCategory)

        listOf(
            JsonDataException("Missing required field"),
            JsonEncodingException("Malformed JSON"),
            SerializationException("Unexpected token"),
            JSONException("Unterminated object"),
            ApiParsingException("Payload inválido", fieldOrContext = "products.items")
        ).forEach { parseThrowable ->
            val mapped = MapeadorErroresApi.mapear(parseThrowable)
            assertTrue("Debe mapear ${parseThrowable.javaClass.simpleName} como ParsingError", mapped is ErrorApi.ParsingError)
            assertFalse(mapped.isRetryable)
            assertEquals("parsing", mapped.errorCategory)
        }

        val unknown = MapeadorErroresApi.mapear(IllegalArgumentException("Estado inesperado"))
        assertTrue(unknown is ErrorApi.UnknownError)
        assertEquals("Estado inesperado", unknown.userMessage)
    }

    @Test
    fun `safeApiCall y ResultWrapper propagan CancellationException y ofrecen combinadores seguros`() = runBlocking {
        val ok: ResultWrapper<Int> = safeApiCall("TestTag", "okOp") { 21 }
        val doubled = ok.map { it * 2 }
        assertTrue(doubled.isSuccess)
        assertEquals(42, doubled.getOrNull())
        assertNull(doubled.errorOrNull())

        var capturedError: ErrorApi? = null
        val failed: ResultWrapper<Int> = safeApiCall("TestTag", "failOp") {
            throw SocketTimeoutException("Timeout")
        }
        failed.onError { capturedError = it }
        assertTrue(failed.isError)
        assertTrue(capturedError is ErrorApi.NetworkError)
        assertEquals(-1, failed.getOrElse { -1 })

        var threwApiResult = false
        try {
            failed.getOrThrow()
        } catch (e: ApiResultException) {
            threwApiResult = e.error is ErrorApi.NetworkError
        }
        assertTrue(threwApiResult)

        var cancellationRethrown = false
        try {
            safeApiCall("TestTag", "cancelOp") {
                throw CancellationException("Cancelado")
            }
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }
        assertTrue("CancellationException nunca debe ser absorbida por safeApiCall", cancellationRethrown)
    }

    @Test
    fun `repositorios estandarizan errores de red, servidor y parsing mediante ResultWrapper`(): Unit = runBlocking {
        val context = obtenerContextoPrueba()

        // 1. RepositorioCatalogo: servidor 500 -> ServerError, payload corrupto -> ParsingError
        val server500Api = object : BaseFakeEleganAuthApi() {
            override suspend fun products(): Map<String, Any?> =
                throw httpError(500, """{"detail":"INTERNAL_ERROR"}""")

            override suspend fun productById(productId: String): Map<String, Any?> =
                mapOf("unexpected" to "sin_id_ni_nombre")
        }
        val catalogoRepo = RepositorioCatalogo(apiProvider = { server500Api })
        val catalogRefresh = catalogoRepo.refreshProductsResult()
        assertTrue(catalogRefresh is ResultWrapper.Error)
        assertTrue((catalogRefresh as ResultWrapper.Error).error is ErrorApi.ServerError)
        assertTrue(catalogoRepo.observeApiError().first() is ErrorApi.ServerError)

        val detailResult = catalogoRepo.getProductByIdResult("prod_broken")
        assertTrue(detailResult is ResultWrapper.Error)
        assertTrue((detailResult as ResultWrapper.Error).error is ErrorApi.ParsingError)

        // 2. RepositorioCategorias: payload inválido -> ParsingError preservando lista previa válida
        var returnMalformedCategories = false
        val categoriasRepo = RepositorioCategorias(
            fetchRemotePayload = {
                if (returnMalformedCategories) {
                    mapOf("unexpected_key" to 123)
                } else {
                    mapOf("items" to listOf(mapOf("id" to "trajes", "title" to "Trajes")))
                }
            }
        )
        assertTrue(categoriasRepo.fetchCategoriesResult(force = true) is ResultWrapper.Success)
        assertEquals(1, categoriasRepo.observeCategories().first().size)

        returnMalformedCategories = true
        val malformedCatResult = categoriasRepo.fetchCategoriesResult(force = true)
        assertTrue(malformedCatResult is ResultWrapper.Error)
        assertTrue((malformedCatResult as ResultWrapper.Error).error is ErrorApi.ParsingError)
        assertEquals(
            "La lista previa válida debe preservarse ante ParsingError",
            1,
            categoriasRepo.observeCategories().first().size
        )

        // 3. RepositorioAnuncios: error de red -> NetworkError
        val offlineApi = object : BaseFakeEleganAuthApi() {
            override suspend fun announcements(): Map<String, Any?> = throw IOException("Offline")
            override suspend fun getCart(authorization: String): Map<String, Any?> =
                throw httpError(401, """{"detail":"UNAUTHORIZED"}""")
            override suspend fun getOrders(authorization: String, limit: Int, cursor: String?): Map<String, Any?> =
                throw SocketTimeoutException("Timeout orders")
        }
        val anunciosRepo = RepositorioAnuncios(apiProvider = { offlineApi })
        val annResult = anunciosRepo.refreshAnnouncementsResult()
        assertTrue(annResult is ResultWrapper.Error)
        assertTrue((annResult as ResultWrapper.Error).error is ErrorApi.NetworkError)

        // 4. RepositorioCarrito: HTTP 401 -> UnauthorizedError
        val carritoRepo = RepositorioCarrito(
            appContext = context,
            apiProvider = { offlineApi },
            tokenProvider = { "valid_jwt_token" }
        )
        val cartResult = carritoRepo.refreshCartResult()
        assertTrue(cartResult is ResultWrapper.Error)
        assertTrue((cartResult as ResultWrapper.Error).error is ErrorApi.UnauthorizedError)
        assertTrue(carritoRepo.observeCartApiError().first() is ErrorApi.UnauthorizedError)

        // 5. RepositorioPedidos: timeout -> NetworkError (isTimeout = true)
        val pedidosRepo = RepositorioPedidos(
            appContext = context,
            carritoRepo = carritoRepo,
            apiProvider = { offlineApi },
            tokenProvider = { "valid_jwt_token" }
        )
        val ordersResult = pedidosRepo.refreshOrdersResult()
        assertTrue(ordersResult is ResultWrapper.Error)
        val ordersError = (ordersResult as ResultWrapper.Error).error
        assertTrue(ordersError is ErrorApi.NetworkError && ordersError.isTimeout)
        assertTrue(pedidosRepo.observeOrdersApiError().first() is ErrorApi.NetworkError)
    }

    @Test
    fun `pedidos conservan la lista anterior cuando falla la carga y permiten reintentar`() = runBlocking {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        var failOrdersRequest = false
        val ordersApi = object : BaseFakeEleganAuthApi() {
            override suspend fun getOrders(
                authorization: String,
                limit: Int,
                cursor: String?
            ): Map<String, Any?> {
                if (failOrdersRequest) throw SocketTimeoutException("Timeout orders")
                return mapOf(
                    "items" to listOf(
                        mapOf(
                            "id" to "order_profile_001",
                            "total" to 1250,
                            "status" to "confirmed"
                        )
                    ),
                    "hasMore" to false,
                    "nextCursor" to null
                )
            }
        }
        val carritoRepo = RepositorioCarrito(
            appContext = context,
            apiProvider = { ordersApi },
            tokenProvider = { "valid_jwt_token" }
        )
        val pedidosRepo = RepositorioPedidos(
            appContext = context,
            carritoRepo = carritoRepo,
            apiProvider = { ordersApi },
            tokenProvider = { "valid_jwt_token" }
        )

        val initialResult = pedidosRepo.refreshOrdersResult()
        assertTrue(initialResult is ResultWrapper.Success)
        assertEquals(listOf("order_profile_001"), pedidosRepo.observeOrders().first().map { it.id })

        failOrdersRequest = true
        val failedResult = pedidosRepo.refreshOrdersResult()
        assertTrue(failedResult is ResultWrapper.Error)
        assertEquals(
            "El fallo de red no debe borrar los pedidos ya cargados",
            listOf("order_profile_001"),
            pedidosRepo.observeOrders().first().map { it.id }
        )
        assertTrue(pedidosRepo.observeOrdersApiError().first() is ErrorApi.NetworkError)

        failOrdersRequest = false
        val retryResult = pedidosRepo.refreshOrdersResult()
        assertTrue(retryResult is ResultWrapper.Success)
        assertEquals(null, pedidosRepo.observeOrdersApiError().first())
        assertEquals(listOf("order_profile_001"), pedidosRepo.observeOrders().first().map { it.id })
    }

    @Test
    fun `fallo al paginar pedidos conserva la lista y permite reintentar`() = runBlocking {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        var failOlderPage = true
        val ordersApi = object : BaseFakeEleganAuthApi() {
            override suspend fun getOrders(
                authorization: String,
                limit: Int,
                cursor: String?
            ): Map<String, Any?> {
                if (cursor == "cursor_older" && failOlderPage) {
                    throw SocketTimeoutException("Timeout older orders")
                }
                return if (cursor == null) {
                    mapOf(
                        "items" to listOf(mapOf("id" to "order_recent", "total" to 1000, "status" to "confirmed")),
                        "hasMore" to true,
                        "nextCursor" to "cursor_older"
                    )
                } else {
                    mapOf(
                        "items" to listOf(mapOf("id" to "order_older", "total" to 900, "status" to "confirmed")),
                        "hasMore" to false,
                        "nextCursor" to null
                    )
                }
            }
        }
        val carritoRepo = RepositorioCarrito(
            appContext = context,
            apiProvider = { ordersApi },
            tokenProvider = { "valid_jwt_token" }
        )
        val pedidosRepo = RepositorioPedidos(
            appContext = context,
            carritoRepo = carritoRepo,
            apiProvider = { ordersApi },
            tokenProvider = { "valid_jwt_token" }
        )

        pedidosRepo.refreshOrdersResult()
        assertTrue(pedidosRepo.hasMoreOrders())

        var failed = false
        try {
            pedidosRepo.loadOlderOrders()
        } catch (_: SocketTimeoutException) {
            failed = true
        }
        assertTrue("El timeout de la página adicional debe propagarse al ViewModel", failed)
        assertEquals(listOf("order_recent"), pedidosRepo.observeOrders().first().map { it.id })
        assertTrue("Un fallo no debe consumir el cursor", pedidosRepo.hasMoreOrders())

        failOlderPage = false
        pedidosRepo.loadOlderOrders()
        assertEquals(
            listOf("order_recent", "order_older"),
            pedidosRepo.observeOrders().first().map { it.id }
        )
        assertTrue(!pedidosRepo.hasMoreOrders())
    }

    @Test
    fun `repositorio pedidos y mapeador traducen HTTP 409 INSUFFICIENT_STOCK con mensaje claro y clasificacion de negocio`() = runBlocking {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        var currentErrorBody = """{"detail":"INSUFFICIENT_STOCK"}"""
        val stockConflictApi = object : BaseFakeEleganAuthApi() {
            override suspend fun createPaymentOrder(
                authorization: String,
                request: Map<String, Any?>
            ): Map<String, Any?> = throw httpError(409, currentErrorBody)
        }
        val carritoRepo = RepositorioCarrito(
            appContext = context,
            apiProvider = { stockConflictApi },
            tokenProvider = { "valid_jwt_token" }
        )
        val pedidosRepo = RepositorioPedidos(
            appContext = context,
            carritoRepo = carritoRepo,
            apiProvider = { stockConflictApi },
            tokenProvider = { "valid_jwt_token" }
        )

        val simpleError = runCatching {
            pedidosRepo.createPaymentOrder(
                paymentMethod = "bank_transfer",
                bankAccountId = "acc-1",
                cashOnDeliveryAccepted = false,
                customerName = "Cliente",
                email = "cliente@example.com",
                phone = "8095551234",
                address = "Calle 1",
                city = "Santo Domingo",
                couponCode = "",
                selectedCartItemIds = listOf("item-1")
            )
        }.exceptionOrNull() as? ErrorCrearPedidoApi

        assertTrue("Debe lanzar ErrorCrearPedidoApi", simpleError != null)
        assertEquals(409, simpleError!!.statusCode)
        assertEquals("INSUFFICIENT_STOCK", simpleError.backendDetail)
        assertTrue(simpleError.esErrorNegocioValidacion)
        assertTrue(simpleError.requiereRefrescarCarrito)
        assertTrue(
            "El mensaje debe explicar la falta de inventario en español sin exponer HTTP 409 técnico",
            simpleError.message.orEmpty().contains("inventario disponible", ignoreCase = true) &&
                !simpleError.message.orEmpty().contains("HTTP 409")
        )

        currentErrorBody = """{"detail":"INSUFFICIENT_STOCK","productName":"Camisa Polo","availableStock":3}"""
        val detailedError = runCatching {
            pedidosRepo.createPaymentOrder(
                paymentMethod = "bank_transfer",
                bankAccountId = "acc-1",
                cashOnDeliveryAccepted = false,
                customerName = "Cliente",
                email = "cliente@example.com",
                phone = "8095551234",
                address = "Calle 1",
                city = "Santo Domingo",
                couponCode = "",
                selectedCartItemIds = listOf("item-1")
            )
        }.exceptionOrNull() as? ErrorCrearPedidoApi

        assertTrue(detailedError != null)
        assertEquals("Camisa Polo", detailedError!!.productName)
        assertEquals(3, detailedError.availableStock)
        assertTrue(detailedError.message.orEmpty().contains("Camisa Polo"))
        assertTrue(detailedError.message.orEmpty().contains("3"))

        val mappedStock = MapeadorErroresApi.mapear(httpError(409, """{"detail":"INSUFFICIENT_STOCK"}"""))
        assertTrue(mappedStock is ErrorApi.ClientError)
        assertEquals("INSUFFICIENT_STOCK", (mappedStock as ErrorApi.ClientError).backendCode)
        assertTrue(mappedStock.userMessage.contains("inventario disponible", ignoreCase = true))
    }
}
