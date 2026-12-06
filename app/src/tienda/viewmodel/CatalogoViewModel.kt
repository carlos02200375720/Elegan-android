package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.data.error.ErrorApi
import com.example.data.model.Announcement
import com.example.data.model.AtribucionRecomendacion
import com.example.data.model.CategoryItem
import com.example.data.model.Product
import com.example.data.model.productCategory
import com.example.data.model.productId
import com.example.data.model.productInStock
import com.example.data.observability.MonitorErrores
import com.example.data.repository.EleganRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * ViewModel dedicado a los flujos de Inicio, Catálogo, Categorías y Detalle de Producto.
 * Usa Paging 3 ([pagedFeedProducts] y [pagedCatalogProducts]) para cargar miles de productos
 * de forma paginada sin mantener todo el catálogo en RAM.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class CatalogoViewModel(
    private val repository: EleganRepository,
    autoLoad: Boolean = true,
    private val enablePaging: Boolean = autoLoad,
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val searchDebounceMs: Long = 220L
) : ViewModel() {

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory.asStateFlow()

    private val _selectedProduct = MutableStateFlow<Product?>(null)
    val selectedProduct: StateFlow<Product?> = _selectedProduct.asStateFlow()

    private val _recommendedProducts = MutableStateFlow<List<Product>>(emptyList())
    val recommendedProducts: StateFlow<List<Product>> = _recommendedProducts.asStateFlow()
    private var requestedRecommendationsFor: String = ""
    private var inFlightDetailProductId: String? = null
    private val detailRecommendationsCache =
        LinkedHashMap<String, List<Product>>(MAX_DETAIL_RECOMMENDATION_CACHE, 0.75f, true)

    private val _homeRecommendedProducts = MutableStateFlow<List<Product>>(emptyList())
    val homeRecommendedProducts: StateFlow<List<Product>> = _homeRecommendedProducts.asStateFlow()
    private val _catalogRecommendedProducts = MutableStateFlow<List<Product>>(emptyList())
    val catalogRecommendedProducts: StateFlow<List<Product>> = _catalogRecommendedProducts.asStateFlow()
    private var homeRecommendationRequest = 0
    private var catalogRecommendationRequest = 0
    private var homeRecommendationsLoaded = false
    private var homeRecommendationsInFlight = false
    private val catalogRecommendationsCache = LinkedHashMap<String, List<Product>>()
    private var currentCatalogRecommendationKey: String = ALL_CATEGORY_CACHE_KEY
    private var inFlightCatalogRecommendationKey: String? = null

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val homePagingRefreshTrigger = MutableStateFlow(0L)
    private val catalogPagingRefreshTrigger = MutableStateFlow(0L)

    val products: StateFlow<List<Product>> = repository.observeProducts()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val inStockProducts: StateFlow<List<Product>> = products
        .map { list -> list.filter(Product::productInStock) }
        .flowOn(computationDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    /** Flujo paginado de Paging 3 para el feed principal de Inicio (solo productos en stock). */
    val pagedFeedProducts: Flow<PagingData<Product>> = if (enablePaging) {
        homePagingRefreshTrigger
            .flatMapLatest {
                flow {
                    emit(PagingData.empty<Product>())
                    emitAll(
                        repository.observePersonalizedPagedProducts(
                            placement = "home",
                            category = null,
                            query = null
                        )
                    )
                }
            }
            .cachedIn(viewModelScope)
    } else {
        flowOf(PagingData.empty())
    }

    private val debouncedSearchQuery: Flow<String> = _searchQuery
        .map { it.trim() }
        .debounce { query -> if (query.isEmpty()) 0L else searchDebounceMs }
        .distinctUntilChanged()

    /** Flujo paginado de Paging 3 para el Catálogo filtrado por categoría y búsqueda con debounce. */
    val pagedCatalogProducts: Flow<PagingData<Product>> = if (enablePaging) {
        combine(
            _selectedCategory,
            debouncedSearchQuery,
            catalogPagingRefreshTrigger
        ) { category, query, trigger ->
            Triple(category, query.ifBlank { null }, trigger)
        }
            .distinctUntilChanged()
            .flatMapLatest { (category, query, _) ->
                flow {
                    emit(PagingData.empty())
                    emitAll(
                        repository.observePersonalizedPagedProducts(
                            placement = "catalog",
                            category = category,
                            query = query
                        )
                    )
                }
            }
            .cachedIn(viewModelScope)
    } else {
        flowOf(PagingData.empty())
    }

    val announcements: StateFlow<List<Announcement>> = repository.observeAnnouncements()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val categories: StateFlow<List<CategoryItem>> = repository.observeCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val categoryTitleById: StateFlow<Map<String, String>> = categories
        .map { list -> list.associate { it.id to it.title.trim() } }
        .flowOn(computationDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyMap()
        )

    val isLoadingProducts: StateFlow<Boolean> = repository.observeProductsLoading()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    val productsApiError: StateFlow<ErrorApi?> = repository.observeProductsApiError()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    val productsError: StateFlow<String?> = repository.observeProductsError()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    private val _initialCategoriesResolved = MutableStateFlow(!autoLoad)
    val initialCategoriesResolved: StateFlow<Boolean> = _initialCategoriesResolved.asStateFlow()

    private val _initialAnnouncementsResolved = MutableStateFlow(!autoLoad)
    val initialAnnouncementsResolved: StateFlow<Boolean> = _initialAnnouncementsResolved.asStateFlow()

    private val _initialHomeRecommendationsResolved = MutableStateFlow(!autoLoad)
    val initialHomeRecommendationsResolved: StateFlow<Boolean> =
        _initialHomeRecommendationsResolved.asStateFlow()

    init {
        viewModelScope.launch {
            debouncedSearchQuery.collect { query ->
                if (query.isNotBlank()) {
                    runCatching {
                        repository.recordLearningEvent(
                            eventType = "search",
                            placement = "search",
                            queryLength = query.length.coerceAtMost(200)
                        )
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        MonitorErrores.registrarAdvertencia(
                            "EleganLearningEvents",
                            "No se pudo registrar la búsqueda de forma analítica.",
                            error
                        )
                    }
                }
            }
        }
        if (autoLoad) {
            refreshAnnouncements()
            loadCategoriesOnce()
            loadHomeRecommendations()
            loadCatalogRecommendations(category = null)
        }
    }

    fun clearPersonalizationCaches(resetInitialResolution: Boolean = false) {
        homeRecommendationsLoaded = false
        homeRecommendationsInFlight = false
        catalogRecommendationsCache.clear()
        inFlightCatalogRecommendationKey = null
        detailRecommendationsCache.clear()
        inFlightDetailProductId = null
        if (resetInitialResolution) {
            _initialHomeRecommendationsResolved.value = false
            _homeRecommendedProducts.value = emptyList()
            _catalogRecommendedProducts.value = emptyList()
            _recommendedProducts.value = emptyList()
        }
    }

    fun refreshProducts() {
        if (enablePaging) {
            homePagingRefreshTrigger.value += 1L
            catalogPagingRefreshTrigger.value += 1L
        } else {
            viewModelScope.launch {
                repository.refreshProducts()
            }
        }
    }

    fun refreshPersonalizedHomeFeed() =
        loadHomeRecommendations(refreshPagedFeed = false, forceRefresh = true)

    fun refreshPersonalizedCatalogFeed() =
        loadCatalogRecommendations(
            category = _selectedCategory.value,
            refreshPagedCatalog = false,
            forceRefresh = true
        )

    fun refreshAnnouncements() {
        viewModelScope.launch {
            try {
                repository.refreshAnnouncements()
            } finally {
                _initialAnnouncementsResolved.value = true
            }
        }
    }

    fun loadCategoriesOnce() {
        viewModelScope.launch {
            try {
                repository.loadCategoriesOnce()
            } finally {
                _initialCategoriesResolved.value = true
            }
        }
    }

    fun refreshCategories() {
        viewModelScope.launch {
            try {
                repository.refreshCategories()
            } finally {
                _initialCategoriesResolved.value = true
            }
        }
    }

    fun refreshSelectedProduct() {
        val productId = _selectedProduct.value?.productId()?.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            try {
                val fresh = repository.getProductById(productId)
                if (fresh != null && _selectedProduct.value?.productId() == productId) {
                    _selectedProduct.value = fresh
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganCatalog",
                    "No se pudo actualizar el producto abierto en tiempo real.",
                    e
                )
            }
        }
    }

    fun setCategory(category: String?) {
        val cleanCategory = category?.takeIf { it.isNotBlank() }
        if (_selectedCategory.value == cleanCategory) {
            loadCatalogRecommendations(cleanCategory)
            return
        }
        _selectedCategory.value = cleanCategory
        loadCatalogRecommendations(cleanCategory)
        if (cleanCategory != null) {
            viewModelScope.launch {
                runCatching {
                    repository.recordLearningEvent(
                        eventType = "category_view",
                        categoryId = cleanCategory,
                        placement = "catalog"
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    MonitorErrores.registrarAdvertencia(
                        "EleganLearningEvents",
                        "No se pudo registrar la consulta de categoría.",
                        error
                    )
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    private fun prepararAtribucionesRecomendadas(
        products: List<Product>,
        placement: String
    ) {
        if (products.isEmpty()) return
        val requestId = UUID.randomUUID().toString()
        products.forEachIndexed { index, product ->
            val productId = product.productId()
            AtribucionRecomendacion.registrar(
                requestId = requestId,
                placement = placement,
                productId = productId,
                position = index,
                modelVersion = repository.getRecommendationModelVersion(placement, productId)
            )
        }
    }

    private suspend fun registrarImpresionSiNecesaria(
        attribution: AtribucionRecomendacion.Contexto
    ) {
        if (!AtribucionRecomendacion.marcarImpresionRegistrada(attribution.impressionId)) return
        try {
            repository.recordLearningEvent(
                eventType = "recommendation_impression",
                productId = attribution.productId,
                placement = attribution.placement,
                source = "recommendation",
                position = attribution.position,
                modelVersion = attribution.modelVersion,
                recommendationRequestId = attribution.recommendationRequestId,
                impressionId = attribution.impressionId
            )
        } catch (error: Exception) {
            AtribucionRecomendacion.cancelarRegistroImpresion(attribution.impressionId)
            throw error
        }
    }

    fun recordRecommendationImpression(productId: String, placement: String) {
        if (productId.isBlank()) return
        val attribution = AtribucionRecomendacion.obtener(placement, productId) ?: return
        viewModelScope.launch {
            try {
                registrarImpresionSiNecesaria(attribution)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganLearningEvents",
                    "No se pudo registrar la impresión visible de una recomendación.",
                    error
                )
            }
        }
    }

    fun loadHomeRecommendations(
        refreshPagedFeed: Boolean = false,
        forceRefresh: Boolean = false
    ) {
        if (refreshPagedFeed) {
            homePagingRefreshTrigger.value += 1L
        }
        if (!forceRefresh && !refreshPagedFeed && (homeRecommendationsInFlight || homeRecommendationsLoaded)) {
            return
        }
        val request = ++homeRecommendationRequest
        homeRecommendationsInFlight = true
        viewModelScope.launch {
            try {
                val items = repository.getRecommendations(placement = "home", limit = 12)
                if (request == homeRecommendationRequest) {
                    _homeRecommendedProducts.value = items
                    homeRecommendationsLoaded = true
                    prepararAtribucionesRecomendadas(items, "home")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganRecommendations",
                    "No se pudieron cargar las recomendaciones de Inicio desde el backend.",
                    e
                )
            } finally {
                if (request == homeRecommendationRequest) {
                    homeRecommendationsInFlight = false
                    _initialHomeRecommendationsResolved.value = true
                }
            }
        }
    }

    fun recordRecommendationClick(productId: String, placement: String) {
        if (productId.isBlank()) return
        viewModelScope.launch {
            try {
                val attribution = AtribucionRecomendacion.obtener(placement, productId)
                if (attribution != null) registrarImpresionSiNecesaria(attribution)
                repository.recordLearningEvent(
                    eventType = "recommendation_click",
                    productId = productId,
                    placement = placement,
                    source = "recommendation",
                    modelVersion = attribution?.modelVersion
                        ?: repository.getRecommendationModelVersion(placement, productId),
                    recommendationRequestId = attribution?.recommendationRequestId,
                    impressionId = attribution?.impressionId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganLearningEvents",
                    "No se pudo registrar el clic de una recomendación.",
                    e
                )
            }
        }
    }

    fun recordProductView(productId: String, source: String) {
        if (productId.isBlank()) return
        viewModelScope.launch {
            try {
                repository.recordProductView(productId, source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganRecommendations",
                    "No se pudo registrar la visita al producto.",
                    e
                )
            }
        }
    }

    private fun catalogCacheKey(category: String?): String =
        category?.trim()?.takeIf { it.isNotBlank() } ?: ALL_CATEGORY_CACHE_KEY

    private fun storeCatalogRecommendationCache(key: String, items: List<Product>) {
        catalogRecommendationsCache.remove(key)
        catalogRecommendationsCache[key] = items
        if (catalogRecommendationsCache.size > MAX_CATALOG_RECOMMENDATION_CACHE) {
            val oldestKey = catalogRecommendationsCache.keys.firstOrNull()
            if (oldestKey != null) {
                catalogRecommendationsCache.remove(oldestKey)
            }
        }
    }

    private fun storeDetailRecommendationCache(productId: String, items: List<Product>) {
        detailRecommendationsCache[productId] = items
        if (detailRecommendationsCache.size > MAX_DETAIL_RECOMMENDATION_CACHE) {
            val oldestKey = detailRecommendationsCache.keys.firstOrNull()
            if (oldestKey != null) {
                detailRecommendationsCache.remove(oldestKey)
            }
        }
    }

    fun loadCatalogRecommendations(
        category: String?,
        refreshPagedCatalog: Boolean = false,
        forceRefresh: Boolean = false
    ) {
        val cleanCategory = category?.trim()?.takeIf { it.isNotBlank() }
        val cacheKey = catalogCacheKey(cleanCategory)
        currentCatalogRecommendationKey = cacheKey
        if (refreshPagedCatalog) {
            catalogPagingRefreshTrigger.value += 1L
        }

        val cached = catalogRecommendationsCache[cacheKey]
        if (cached != null) {
            _catalogRecommendedProducts.value = cached
            if (!forceRefresh && !refreshPagedCatalog) {
                return
            }
        } else {
            if (!forceRefresh && !refreshPagedCatalog && inFlightCatalogRecommendationKey == cacheKey) {
                return
            }
            if (cleanCategory != null) {
                val categoryMatches = catalogRecommendationsCache[ALL_CATEGORY_CACHE_KEY]
                    .orEmpty()
                    .filter { it.productCategory() == cleanCategory }
                if (categoryMatches.isNotEmpty()) {
                    _catalogRecommendedProducts.value = categoryMatches
                }
            }
        }

        val request = ++catalogRecommendationRequest
        inFlightCatalogRecommendationKey = cacheKey
        viewModelScope.launch {
            try {
                val items = repository.getRecommendations(
                    placement = "catalog",
                    category = cleanCategory,
                    limit = 12
                )
                storeCatalogRecommendationCache(cacheKey, items)
                if (request == catalogRecommendationRequest && currentCatalogRecommendationKey == cacheKey) {
                    _catalogRecommendedProducts.value = items
                    prepararAtribucionesRecomendadas(items, "catalog")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganRecommendations",
                    "No se pudieron cargar las recomendaciones del Catálogo desde el backend.",
                    e
                )
            } finally {
                if (request == catalogRecommendationRequest) {
                    inFlightCatalogRecommendationKey = null
                }
            }
        }
    }

    fun loadRecommendedProducts(
        productId: String,
        forceRefresh: Boolean = false
    ) {
        val cleanId = productId.trim()
        val isSameProduct = requestedRecommendationsFor == cleanId
        requestedRecommendationsFor = cleanId
        if (cleanId.isBlank()) {
            _recommendedProducts.value = emptyList()
            inFlightDetailProductId = null
            return
        }

        val cached = detailRecommendationsCache[cleanId]
        if (cached != null) {
            _recommendedProducts.value = cached
            if (!forceRefresh) {
                return
            }
        } else {
            if (!forceRefresh && inFlightDetailProductId == cleanId) {
                return
            }
            if (!isSameProduct) {
                _recommendedProducts.value = emptyList()
            }
        }

        inFlightDetailProductId = cleanId
        viewModelScope.launch {
            try {
                val result = repository.getRecommendedProducts(cleanId)
                    .filter { it.productId() != cleanId }
                storeDetailRecommendationCache(cleanId, result)
                if (requestedRecommendationsFor == cleanId) {
                    _recommendedProducts.value = result
                    prepararAtribucionesRecomendadas(result, "detail")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganCatalog",
                    "No se pudieron cargar los productos recomendados desde el backend.",
                    e
                )
            } finally {
                if (inFlightDetailProductId == cleanId) {
                    inFlightDetailProductId = null
                }
            }
        }
    }

    fun selectProduct(product: Product) {
        _selectedProduct.value = product
        val productId = product.productId()
        if (productId.isNotBlank()) {
            loadRecommendedProducts(productId)
            viewModelScope.launch {
                try {
                    val fresh = repository.getProductById(productId)
                    if (fresh != null && _selectedProduct.value?.productId() == productId) {
                        _selectedProduct.value = fresh
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MonitorErrores.registrarAdvertencia(
                        "EleganCatalog",
                        "No se pudo refrescar el detalle del producto $productId.",
                        e
                    )
                }
            }
        }
    }

    fun selectProductById(
        productId: String,
        onFound: () -> Unit,
        onNotFound: () -> Unit = {}
    ) {
        val cleanId = productId.trim()
        if (cleanId.isBlank()) {
            onNotFound()
            return
        }
        val localProduct = products.value.firstOrNull { it.productId() == cleanId }
            ?: products.value.firstOrNull { it.productId().equals(cleanId, ignoreCase = true) }
        if (localProduct != null) {
            selectProduct(localProduct)
            onFound()
            return
        }
        loadRecommendedProducts(cleanId)
        viewModelScope.launch {
            try {
                val remoteProduct = repository.getProductById(cleanId)
                if (remoteProduct != null) {
                    _selectedProduct.value = remoteProduct
                    val resolvedId = remoteProduct.productId()
                    if (resolvedId.isNotBlank() && resolvedId != cleanId) {
                        loadRecommendedProducts(resolvedId)
                    }
                    onFound()
                } else {
                    onNotFound()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganCatalog",
                    "No se pudo cargar el producto $cleanId por identificador.",
                    e
                )
                onNotFound()
            }
        }
    }

    fun clearSelection() {
        _selectedProduct.value = null
        requestedRecommendationsFor = ""
        inFlightDetailProductId = null
        _recommendedProducts.value = emptyList()
    }

    companion object {
        private const val ALL_CATEGORY_CACHE_KEY = "__all__"
        private const val MAX_CATALOG_RECOMMENDATION_CACHE = 30
        private const val MAX_DETAIL_RECOMMENDATION_CACHE = 40
    }
}
