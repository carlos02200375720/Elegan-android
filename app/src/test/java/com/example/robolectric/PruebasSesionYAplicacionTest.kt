package com.example

import androidx.paging.LoadState
import com.example.data.model.Product
import com.example.data.model.productId
import com.example.data.remote.AuthResponse
import com.example.data.remote.AuthUser
import com.example.data.remote.MobileSession
import com.example.data.repository.EleganRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasSesionYAplicacionTest {

    @Test
    fun `read string from context`() {
        val context = obtenerContextoPrueba()
        val appName = context.getString(R.string.app_name)
        assertEquals("Elegan", appName)
    }

    @Test
    fun `test launch MainActivity`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.setup()
        assertNotNull(controller.get())
    }

    @Test
    fun `session cache stores only a backend token and user identity`() {
        val context = obtenerContextoPrueba()
        MobileSession.clear(context)

        val response = AuthResponse(
            token = "backend_test_token",
            user = AuthUser(
                id = "user-test-001",
                email = "test.cliente@gmail.com",
                name = "Cliente Prueba",
                role = "customer",
                provider = "password"
            )
        )
        MobileSession.save(context, response)

        assertEquals("backend_test_token", MobileSession.token(context))
        assertEquals("user-test-001", MobileSession.userId(context))
        assertEquals("test.cliente@gmail.com", MobileSession.user(context)?.email)
    }

    @Test
    fun `legacy local session token is not accepted as authenticated user`() {
        val context = obtenerContextoPrueba()
        MobileSession.clear(context)

        val legacyResponse = AuthResponse(
            token = "local_session_legacy",
            user = AuthUser(id = "local-user", email = "old@example.com")
        )
        try {
            MobileSession.save(context, legacyResponse)
        } catch (_: IllegalArgumentException) {
            // The session store rejects locally fabricated tokens only through validation.
        }

        assertNull(MobileSession.user(context))
    }

    @Test
    fun `account deletion does not clear local data before backend confirmation`() = runBlocking {
        val context = obtenerContextoPrueba()
        MobileSession.clear(context)

        val repo = EleganRepository(context)
        val sampleProduct = Product(
            id = "backend_prod_delete_test",
            name = "Camisa Sartorial",
            categoryId = "camisa",
            price = 89.0,
            imageUrl = "https://cdn.example.com/camisa.jpg"
        )
        repo.addToCart(sampleProduct, "M", 1L, "Negro")
        repo.setProductSaved(sampleProduct.productId(), true)

        try {
            repo.deleteUserAccountData()
            throw AssertionError("La eliminación debe exigir una sesión autenticada.")
        } catch (_: IllegalStateException) {
            // Sin token no se contacta el backend ni se borra el contenido local.
        }

        assertTrue(repo.observeCart().first().isNotEmpty())
        assertTrue(repo.observeSavedProductIds().first().isNotEmpty())
    }

    @Test
    fun `splash keeps waiting on initial empty frame and while products refresh`() {
        val notLoading = LoadState.NotLoading(endOfPaginationReached = false)
        val loading = LoadState.Loading
        val error = LoadState.Error(RuntimeException("Sin red"))

        // Frame 0 vacío antes de iniciar la carga: NO debe liberar el splash prematuramente.
        assertFalse(
            estaFeedInicialListo(
                itemCount = 0,
                combinedRefresh = notLoading,
                sourceRefresh = notLoading,
                mediatorRefresh = null,
                hasSeenRefreshLoading = false
            )
        )

        // Mientras los productos están cargando (con o sin caché local): sigue esperando.
        assertFalse(
            estaFeedInicialListo(
                itemCount = 0,
                combinedRefresh = loading,
                sourceRefresh = notLoading,
                mediatorRefresh = loading,
                hasSeenRefreshLoading = true
            )
        )
        assertFalse(
            estaFeedInicialListo(
                itemCount = 5,
                combinedRefresh = loading,
                sourceRefresh = notLoading,
                mediatorRefresh = loading,
                hasSeenRefreshLoading = true
            )
        )

        // Cuando llegan los productos y termina el refresh: listo para ocultar el splash.
        assertTrue(
            estaFeedInicialListo(
                itemCount = 8,
                combinedRefresh = notLoading,
                sourceRefresh = notLoading,
                mediatorRefresh = notLoading,
                hasSeenRefreshLoading = true
            )
        )

        // Si el backend responde 0 productos tras completar la carga: libera el splash.
        assertTrue(
            estaFeedInicialListo(
                itemCount = 0,
                combinedRefresh = notLoading,
                sourceRefresh = notLoading,
                mediatorRefresh = notLoading,
                hasSeenRefreshLoading = true
            )
        )

        // Si la red falla: libera el splash para mostrar caché offline o botón de reintento.
        assertTrue(
            estaFeedInicialListo(
                itemCount = 0,
                combinedRefresh = error,
                sourceRefresh = notLoading,
                mediatorRefresh = error,
                hasSeenRefreshLoading = true
            )
        )

        // Tras rotación con productos ya cargados en memoria (sin nuevo estado Loading): listo de inmediato.
        assertTrue(
            estaFeedInicialListo(
                itemCount = 6,
                combinedRefresh = notLoading,
                sourceRefresh = notLoading,
                mediatorRefresh = notLoading,
                hasSeenRefreshLoading = false
            )
        )
    }
}
