package com.example

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.testing.TestPager
import androidx.paging.testing.asSnapshot
import com.example.data.model.Product
import com.example.data.repository.EleganRepository
import com.example.data.repository.PaginaProductos
import com.example.data.repository.ProductosPagingSource
import com.example.data.repository.RepositorioAnuncios
import com.example.data.repository.RepositorioCarrito
import com.example.data.repository.RepositorioCatalogo
import com.example.data.repository.RepositorioCategorias
import com.example.data.repository.RepositorioComentarios
import com.example.data.repository.RepositorioEstadisticasPublicaciones
import com.example.data.repository.RepositorioGuardadosYLikes
import com.example.data.repository.RepositorioMedia
import com.example.data.repository.RepositorioMensajesSoporte
import com.example.data.repository.RepositorioPedidos
import com.example.data.repository.RepositorioPerfilYCuenta
import com.example.data.repository.extractPaginaProductos
import com.example.ui.viewmodel.CatalogoViewModel
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasPagingProductosTest {

    private fun productMap(
        index: Int,
        categoryId: String = "trajes",
        inStock: Boolean = true
    ): Map<String, Any?> = mapOf(
        "id" to "prod_$index",
        "name" to "Traje Elegante $index",
        "description" to "Confección italiana número $index",
        "categoryId" to categoryId,
        "price" to (4500.0 + index),
        "inStock" to inStock
    )

    @Test
    fun `extractPaginaProductos interpreta metadatos de paginacion y detecta respuesta legada completa`() {
        val paginatedResponse = mapOf(
            "items" to (1..20).map { productMap(it) },
            "pagination" to mapOf(
                "page" to 1,
                "limit" to 20,
                "total" to 500,
                "totalPages" to 25,
                "hasMore" to true
            )
        )
        val page1 = extractPaginaProductos(paginatedResponse, requestedPage = 1, requestedLimit = 20)
        assertEquals(20, page1.items.size)
        assertEquals(1, page1.page)
        assertEquals(2, page1.nextPage)
        assertEquals(500, page1.totalItems)
        assertTrue(page1.serverPaginated)

        val lastPageResponse = mapOf(
            "items" to (481..500).map { productMap(it) },
            "pagination" to mapOf(
                "page" to 25,
                "limit" to 20,
                "totalPages" to 25,
                "hasMore" to false
            )
        )
        val page25 = extractPaginaProductos(lastPageResponse, requestedPage = 25, requestedLimit = 20)
        assertNull(page25.nextPage)

        // Si un backend legado ignora `limit=20` y devuelve 60 elementos sin metadatos,
        // debe marcar serverPaginated=false y cerrar nextPage=null para evitar bucles.
        val legacyFullDump = mapOf(
            "items" to (1..60).map { productMap(it) }
        )
        val legacyPage = extractPaginaProductos(legacyFullDump, requestedPage = 1, requestedLimit = 20)
        assertEquals(60, legacyPage.items.size)
        assertFalse(legacyPage.serverPaginated)
        assertNull(legacyPage.nextPage)
    }

    @Test
    fun `ProductosPagingSource carga multiples paginas deduplicando IDs solapados y maneja errores`() = runBlocking {
        val source = ProductosPagingSource(
            fetchPage = { page, _, _, _, _ ->
                when (page) {
                    1 -> PaginaProductos(
                        items = listOf(
                            Product(id = "p_1", name = "A", inStock = true),
                            Product(id = "p_2", name = "B", inStock = true),
                            Product(id = "p_out", name = "Agotado", inStock = false)
                        ),
                        page = 1,
                        nextPage = 2,
                        serverPaginated = true
                    )
                    2 -> PaginaProductos(
                        items = listOf(
                            // p_2 repetido por desplazamiento de offset en backend -> debe deduplicarse
                            Product(id = "p_2", name = "B", inStock = true),
                            Product(id = "p_3", name = "C", inStock = true)
                        ),
                        page = 2,
                        nextPage = null,
                        serverPaginated = true
                    )
                    else -> PaginaProductos(emptyList(), page, null)
                }
            },
            inStockOnly = true
        )

        val pager = TestPager(
            config = PagingConfig(pageSize = 2, initialLoadSize = 2, enablePlaceholders = false),
            pagingSource = source
        )

        val page1Result = pager.refresh() as PagingSource.LoadResult.Page
        assertEquals(listOf("p_1", "p_2"), page1Result.data.map { it.id })
        assertNull(page1Result.prevKey)
        assertEquals(2, page1Result.nextKey)

        val page2Result = pager.append() as PagingSource.LoadResult.Page
        assertEquals(listOf("p_3"), page2Result.data.map { it.id })
        assertEquals(1, page2Result.prevKey)
        assertNull(page2Result.nextKey)

        // Error de red debe devolverse como LoadResult.Error sin crashear
        val failingSource = ProductosPagingSource(
            fetchPage = { _, _, _, _, _ -> throw IOException("Sin conexión") }
        )
        val failingPager = TestPager(
            config = PagingConfig(pageSize = 20, enablePlaceholders = false),
            pagingSource = failingSource
        )
        val errorResult = failingPager.refresh()
        assertTrue(errorResult is PagingSource.LoadResult.Error)
    }

    @Test
    fun `RepositorioCatalogo y CatalogoViewModel paginan mil productos bajo demanda sin descargar todo en RAM`() = runBlocking {
        val context = obtenerContextoPrueba()
        val totalCatalogSize = 1_000
        val requestsRecorded = CopyOnWriteArrayList<Triple<Int, Int, Pair<String?, String?>>>()
        val personalizedVisitors = CopyOnWriteArrayList<String?>()

        val fakeApi = object : BaseFakeEleganAuthApi() {
            override suspend fun productsPage(
                page: Int,
                limit: Int,
                category: String?,
                query: String?,
                inStock: Boolean?
            ): Map<String, Any?> {
                requestsRecorded.add(Triple(page, limit, category to query))
                val matching = (1..totalCatalogSize)
                    .asSequence()
                    .map { idx ->
                        val cat = if (idx % 2 == 0) "camisas" else "trajes"
                        productMap(idx, categoryId = cat, inStock = true)
                    }
                    .filter { map ->
                        val catOk = category == null || map["categoryId"] == category
                        val qOk = query == null || (map["name"] as String).contains(query, ignoreCase = true)
                        catOk && qOk
                    }
                    .toList()

                val start = ((page - 1) * limit).coerceAtLeast(0)
                val end = (start + limit).coerceAtMost(matching.size)
                val slice = if (start < end) matching.subList(start, end) else emptyList()
                val hasMore = end < matching.size
                return mapOf(
                    "items" to slice,
                    "pagination" to mapOf(
                        "page" to page,
                        "limit" to limit,
                        "total" to matching.size,
                        "hasMore" to hasMore
                    )
                )
            }

            override suspend fun personalizedProductsPage(
                authorization: String?,
                placement: String,
                page: Int,
                limit: Int,
                category: String?,
                query: String?,
                visitorId: String?
            ): Map<String, Any?> {
                personalizedVisitors.add(visitorId)
                return productsPage(page, limit, category, query, true) + mapOf(
                    "recommendationRequestId" to "request-personalized-test",
                    "modelVersion" to "test-model-v1"
                )
            }
        }

        val catalogoRepo = RepositorioCatalogo(
            apiProvider = { fakeApi },
            visitorIdProvider = { "visitor-test-000001" }
        )

        val personalizedSnapshot = catalogoRepo.observePersonalizedPagedProducts(
            placement = "home",
            pageSize = 20,
            prefetchDistance = 5,
            maxSize = 60
        ).asSnapshot {
            scrollTo(index = 35)
        }
        assertTrue("El feed personalizado debe paginar productos para el visitante", personalizedSnapshot.size >= 40)
        assertTrue(personalizedVisitors.isNotEmpty())
        assertTrue(personalizedVisitors.all { it == "visitor-test-000001" })

        // Simular scroll hasta el elemento 35: solo debe solicitar páginas iniciales, jamás los 1,000 items
        val feedSnapshot = catalogoRepo.observePagedProducts(
            pageSize = 20,
            prefetchDistance = 5,
            maxSize = 60
        ).asSnapshot {
            scrollTo(index = 35)
        }

        assertTrue("Debe cargar al menos 40 productos al hacer scroll al índice 35", feedSnapshot.size >= 40)
        assertTrue("Nunca debe descargar los 1,000 productos en memoria", feedSnapshot.size < 120)
        assertEquals("prod_1", feedSnapshot.first().id)
        assertTrue(requestsRecorded.all { (_, limit, _) -> limit <= 20 })

        // La caché acotada en memoria del repositorio se alimenta con las páginas cargadas
        val cachedProducts = catalogoRepo.observeProducts().first()
        assertTrue(cachedProducts.isNotEmpty())
        assertTrue(cachedProducts.size <= 250)

        // Integración con CatalogoViewModel filtrando por categoría y búsqueda
        val statsRepo = RepositorioEstadisticasPublicaciones()
        val carritoRepo = RepositorioCarrito(context)
        val guardadosRepo = RepositorioGuardadosYLikes(
            appContext = context,
            statsRepo = statsRepo,
            apiProvider = { fakeApi },
            tokenProvider = { null }
        )
        val pedidosRepo = RepositorioPedidos(context, carritoRepo)
        val mensajesRepo = RepositorioMensajesSoporte(context)
        val repo = EleganRepository(
            appContext = context,
            catalogoRepo = catalogoRepo,
            categoriasRepo = RepositorioCategorias(),
            anunciosRepo = RepositorioAnuncios(),
            mediaRepo = RepositorioMedia(context),
            carritoRepo = carritoRepo,
            estadisticasRepo = statsRepo,
            guardadosYLikesRepo = guardadosRepo,
            comentariosRepo = RepositorioComentarios(appContext = context, statsRepo = statsRepo),
            pedidosRepo = pedidosRepo,
            mensajesRepo = mensajesRepo,
            perfilYCuentaRepo = RepositorioPerfilYCuenta(
                appContext = context,
                carritoRepo = carritoRepo,
                guardadosYLikesRepo = guardadosRepo,
                pedidosRepo = pedidosRepo,
                mensajesRepo = mensajesRepo
            )
        )

        val vm = CatalogoViewModel(
            repository = repo,
            autoLoad = false,
            enablePaging = true,
            computationDispatcher = Dispatchers.Unconfined,
            searchDebounceMs = 0L
        )
        vm.setCategory("camisas")
        vm.setSearchQuery("100")

        assertEquals("camisas", vm.selectedCategory.value)
        assertEquals("100", vm.searchQuery.value)

        val filteredSnapshot = withContext(Dispatchers.IO) {
            repo.observePagedProducts(
                category = vm.selectedCategory.value,
                query = vm.searchQuery.value,
                inStockOnly = true,
                pageSize = 20,
                prefetchDistance = 5,
                maxSize = 60
            ).asSnapshot()
        }
        assertTrue(filteredSnapshot.isNotEmpty())
        assertTrue(filteredSnapshot.all { it.categoryId == "camisas" && it.name.contains("100") })
        assertTrue(
            requestsRecorded.any { (_, _, filters) ->
                filters.first == "camisas" && filters.second == "100"
            }
        )
    }

    @Test
    fun `refreshProducts recarga pagedCatalogProducts aunque no cambien categoria ni busqueda`() = runBlocking {
        val context = obtenerContextoPrueba()
        var version = 1
        val requestsCount = java.util.concurrent.atomic.AtomicInteger(0)
        val fakeApi = object : BaseFakeEleganAuthApi() {
            override suspend fun personalizedProductsPage(
                authorization: String?,
                placement: String,
                page: Int,
                limit: Int,
                category: String?,
                query: String?,
                visitorId: String?
            ): Map<String, Any?> {
                requestsCount.incrementAndGet()
                return mapOf(
                    "items" to listOf(
                        mapOf(
                            "id" to "prod_v$version",
                            "name" to "Traje Versión $version",
                            "categoryId" to (category ?: "trajes"),
                            "price" to 5000.0,
                            "inStock" to true
                        )
                    ),
                    "pagination" to mapOf(
                        "page" to page,
                        "limit" to limit,
                        "total" to 1,
                        "hasMore" to false
                    )
                )
            }
        }

        val catalogoRepo = RepositorioCatalogo(
            apiProvider = { fakeApi },
            visitorIdProvider = { "visitor-refresh-test" }
        )
        val statsRepo = RepositorioEstadisticasPublicaciones()
        val carritoRepo = RepositorioCarrito(context)
        val guardadosRepo = RepositorioGuardadosYLikes(
            appContext = context,
            statsRepo = statsRepo,
            apiProvider = { fakeApi },
            tokenProvider = { null }
        )
        val pedidosRepo = RepositorioPedidos(context, carritoRepo)
        val mensajesRepo = RepositorioMensajesSoporte(context)
        val repo = EleganRepository(
            appContext = context,
            catalogoRepo = catalogoRepo,
            categoriasRepo = RepositorioCategorias(),
            anunciosRepo = RepositorioAnuncios(),
            mediaRepo = RepositorioMedia(context),
            carritoRepo = carritoRepo,
            estadisticasRepo = statsRepo,
            guardadosYLikesRepo = guardadosRepo,
            comentariosRepo = RepositorioComentarios(appContext = context, statsRepo = statsRepo),
            pedidosRepo = pedidosRepo,
            mensajesRepo = mensajesRepo,
            perfilYCuentaRepo = RepositorioPerfilYCuenta(
                appContext = context,
                carritoRepo = carritoRepo,
                guardadosYLikesRepo = guardadosRepo,
                pedidosRepo = pedidosRepo,
                mensajesRepo = mensajesRepo
            )
        )

        val vm = CatalogoViewModel(
            repository = repo,
            autoLoad = false,
            enablePaging = true,
            computationDispatcher = Dispatchers.Unconfined,
            searchDebounceMs = 0L
        )

        val initialSnapshot = vm.pagedCatalogProducts.asSnapshot()
        assertEquals(listOf("prod_v1"), initialSnapshot.map { it.id })
        val callsAfterInitial = requestsCount.get()

        version = 2
        vm.refreshProducts()
        val deadline = System.currentTimeMillis() + 3_000L
        var refreshedSnapshot: List<Product> = emptyList()
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            refreshedSnapshot = vm.pagedCatalogProducts.asSnapshot()
            if (refreshedSnapshot.map { it.id } == listOf("prod_v2")) break
            kotlinx.coroutines.delay(50L)
        }
        assertTrue(requestsCount.get() > callsAfterInitial)
        assertEquals(listOf("prod_v2"), refreshedSnapshot.map { it.id })
    }

    @Test
    fun `recomendaciones se precargan al iniciar y no parpadean al refrescar ni al volver a productos`() = runBlocking {
        val context = obtenerContextoPrueba()
        val homeGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var blockNextHomeFetch = false
        var failNextHomeFetch = false
        val homeCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val catalogCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val detailCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val fakeApi = object : BaseFakeEleganAuthApi() {
            override suspend fun recommendations(
                authorization: String?,
                placement: String,
                category: String?,
                limit: Int,
                visitorId: String?
            ): Map<String, Any?> {
                return when (placement) {
                    "home" -> {
                        val callNum = homeCalls.incrementAndGet()
                        if (blockNextHomeFetch) {
                            homeGate.await()
                        }
                        if (failNextHomeFetch) {
                            throw IOException("Error temporal de red")
                        }
                        mapOf("items" to listOf(productMap(callNum, categoryId = "trajes")))
                    }
                    "catalog" -> {
                        val callNum = catalogCalls.incrementAndGet()
                        mapOf("items" to listOf(productMap(100 + callNum, categoryId = category ?: "trajes")))
                    }
                    else -> mapOf("items" to emptyList<Map<String, Any?>>())
                }
            }

            override suspend fun recommendedProducts(
                productId: String,
                authorization: String?,
                visitorId: String?,
                limit: Int
            ): Map<String, Any?> {
                detailCalls.incrementAndGet()
                val recIndex = if (productId == "prod_A") 201 else 202
                return mapOf("items" to listOf(productMap(recIndex, categoryId = "trajes")))
            }
        }

        val catalogoRepo = RepositorioCatalogo(
            apiProvider = { fakeApi },
            visitorIdProvider = { "visitor-rec-test" }
        )
        val statsRepo = RepositorioEstadisticasPublicaciones()
        val carritoRepo = RepositorioCarrito(context)
        val guardadosRepo = RepositorioGuardadosYLikes(
            appContext = context,
            statsRepo = statsRepo,
            apiProvider = { fakeApi },
            tokenProvider = { null }
        )
        val pedidosRepo = RepositorioPedidos(context, carritoRepo)
        val mensajesRepo = RepositorioMensajesSoporte(context)
        val repo = EleganRepository(
            appContext = context,
            catalogoRepo = catalogoRepo,
            categoriasRepo = RepositorioCategorias(),
            anunciosRepo = RepositorioAnuncios(),
            mediaRepo = RepositorioMedia(context),
            carritoRepo = carritoRepo,
            estadisticasRepo = statsRepo,
            guardadosYLikesRepo = guardadosRepo,
            comentariosRepo = RepositorioComentarios(appContext = context, statsRepo = statsRepo),
            pedidosRepo = pedidosRepo,
            mensajesRepo = mensajesRepo,
            perfilYCuentaRepo = RepositorioPerfilYCuenta(
                appContext = context,
                carritoRepo = carritoRepo,
                guardadosYLikesRepo = guardadosRepo,
                pedidosRepo = pedidosRepo,
                mensajesRepo = mensajesRepo
            )
        )

        val vm = CatalogoViewModel(
            repository = repo,
            autoLoad = true,
            enablePaging = false,
            computationDispatcher = Dispatchers.Unconfined,
            searchDebounceMs = 0L
        )

        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (
                vm.initialHomeRecommendationsResolved.value &&
                vm.homeRecommendedProducts.value.isNotEmpty() &&
                vm.catalogRecommendedProducts.value.isNotEmpty()
            ) break
            kotlinx.coroutines.delay(25L)
        }

        assertTrue(vm.initialHomeRecommendationsResolved.value)
        assertEquals(listOf("prod_1"), vm.homeRecommendedProducts.value.map { it.id })
        assertEquals(listOf("prod_101"), vm.catalogRecommendedProducts.value.map { it.id })
        assertEquals(1, homeCalls.get())
        assertEquals(1, catalogCalls.get())

        // Re-entrar a Inicio o Catálogo sin forceRefresh no debe limpiar ni duplicar llamadas
        vm.loadHomeRecommendations()
        vm.loadCatalogRecommendations(null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(listOf("prod_1"), vm.homeRecommendedProducts.value.map { it.id })
        assertEquals(listOf("prod_101"), vm.catalogRecommendedProducts.value.map { it.id })
        assertEquals(1, homeCalls.get())
        assertEquals(1, catalogCalls.get())

        // Refresco forzado en vuelo NUNCA debe vaciar los recomendados ya mostrados
        blockNextHomeFetch = true
        vm.loadHomeRecommendations(forceRefresh = true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(listOf("prod_1"), vm.homeRecommendedProducts.value.map { it.id })

        // Al completarse el refresco, reemplaza suavemente en su lugar
        homeGate.complete(Unit)
        val refreshDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < refreshDeadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (vm.homeRecommendedProducts.value.map { it.id } == listOf("prod_2")) break
            kotlinx.coroutines.delay(25L)
        }
        assertEquals(listOf("prod_2"), vm.homeRecommendedProducts.value.map { it.id })

        // Si falla un refresco en segundo plano, conserva los recomendados existentes sin parpadear
        blockNextHomeFetch = false
        failNextHomeFetch = true
        vm.loadHomeRecommendations(forceRefresh = true)
        val failDeadline = System.currentTimeMillis() + 1_500L
        while (System.currentTimeMillis() < failDeadline && homeCalls.get() < 3) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            kotlinx.coroutines.delay(25L)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(listOf("prod_2"), vm.homeRecommendedProducts.value.map { it.id })

        // selectProduct precarga y cachea recomendaciones de detalle; volver al producto A es instantáneo
        val prodA = Product(id = "prod_A", name = "Producto A", inStock = true)
        val prodB = Product(id = "prod_B", name = "Producto B", inStock = true)
        vm.selectProduct(prodA)
        val detailADeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < detailADeadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (vm.recommendedProducts.value.map { it.id } == listOf("prod_201")) break
            kotlinx.coroutines.delay(25L)
        }
        assertEquals(listOf("prod_201"), vm.recommendedProducts.value.map { it.id })
        val callsAfterA = detailCalls.get()

        vm.selectProduct(prodB)
        val detailBDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < detailBDeadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (vm.recommendedProducts.value.map { it.id } == listOf("prod_202")) break
            kotlinx.coroutines.delay(25L)
        }
        assertEquals(listOf("prod_202"), vm.recommendedProducts.value.map { it.id })
        val callsAfterB = detailCalls.get()

        // Volver a prodA debe restaurar inmediatamente desde caché sin vaciar ni llamar al servidor
        vm.selectProduct(prodA)
        assertEquals(listOf("prod_201"), vm.recommendedProducts.value.map { it.id })
        vm.loadRecommendedProducts("prod_A")
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(callsAfterB, detailCalls.get())
        assertTrue(callsAfterB > callsAfterA)
    }
}
