package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.data.error.ErrorApi
import com.example.data.model.Announcement
import com.example.data.model.CategoryItem
import com.example.data.model.Product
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

    private val _homeRecommendedProducts = MutableStateFlow<List<Product>>(emptyList())
    val homeRecommendedProducts: StateFlow<List<Product>> = _homeRecommendedProducts.asStateFlow()
    private val _catalogRecommendedProducts = MutableStateFlow<List<Product>>(emptyList())
    val catalogRecommendedProducts: StateFlow<List<Product>> = _catalogRecommendedProducts.asStateFlow()
    private var homeRecommendationRequest = 0
    private var catalogRecommendationRequest = 0

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val pagingRefreshTrigger = MutableStateFlow(0L)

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
        pagingRefreshTrigger
            .flatMapLatest {
                repository.observePagedProducts(
                    category = null,
                    query = null,
                    inStockOnly = true
                )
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
            pagingRefreshTrigger
        ) { category, query, _ ->
            category to query.ifBlank { null }
        }
            .distinctUntilChanged()
            .flatMapLatest { (category, query) ->
                repository.observePagedProducts(
                    category = category,
                    query = query,
                    inStockOnly = true
                )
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
        }
    }

    fun refreshProducts() {
        if (enablePaging) {
            pagingRefreshTrigger.value += 1L
            repository.scheduleBackgroundCatalogSync(force = false)
        } else {
            viewModelScope.launch {
                repository.refreshProducts()
            }
        }
    }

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
        if (_selectedCategory.value == cleanCategory) return
        _selectedCategory.value = cleanCategory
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

    fun loadHomeRecommendations() {
        val request = ++homeRecommendationRequest
        viewModelScope.launch {
            try {
                val items = repository.getRecommendations(placement = "home", limit = 12)
                val modelVersion = repository.getRecommendationModelVersion("home")
                if (request == homeRecommendationRequest) {
                    _homeRecommendedProducts.value = items
                    runCatching {
                        repository.recordLearningEvents(items.mapIndexed { index, item ->
                            mapOf(
                                "eventType" to "recommendation_impression",
                                "productId" to item.productId(),
                                "placement" to "home",
                                "source" to "recommendation",
                                "position" to index,
                                "modelVersion" to modelVersion
                            )
                        })
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        MonitorErrores.registrarAdvertencia(
                            "EleganLearningEvents",
                            "No se pudieron registrar las impresiones de recomendaciones.",
                            error
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganRecommendations",
                    "No se pudieron cargar las recomendaciones de Inicio desde el backend.",
                    e
                )
                if (request == homeRecommendationRequest) {
                    _homeRecommendedProducts.value = emptyList()
                }
            }
        }
    }

    fun recordRecommendationClick(productId: String, placement: String) {
        if (productId.isBlank()) return
        viewModelScope.launch {
            try {
                repository.recordLearningEvent(
                    eventType = "recommendation_click",
                    productId = productId,
                    placement = placement,
                    source = "recommendation",
                    modelVersion = repository.getRecommendationModelVersion(placement, productId)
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

    fun loadCatalogRecommendations(category: String?) {
        val request = ++catalogRecommendationRequest
        viewModelScope.launch {
            try {
                val items = repository.getRecommendations(
                    placement = "catalog",
                    category = category,
                    limit = 12
                )
                val modelVersion = repository.getRecommendationModelVersion("catalog")
                if (request == catalogRecommendationRequest) {
                    _catalogRecommendedProducts.value = items
                    runCatching {
                        repository.recordLearningEvents(items.mapIndexed { index, item ->
                            mapOf(
                                "eventType" to "recommendation_impression",
                                "productId" to item.productId(),
                                "placement" to "catalog",
                                "source" to "recommendation",
                                "position" to index,
                                "modelVersion" to modelVersion
                            )
                        })
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        MonitorErrores.registrarAdvertencia(
                            "EleganLearningEvents",
                            "No se pudieron registrar las impresiones de recomendaciones.",
                            error
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MonitorErrores.registrarAdvertencia(
                    "EleganRecommendations",
                    "No se pudieron cargar las recomendaciones del Catálogo desde el backend.",
                    e
                )
                if (request == catalogRecommendationRequest) {
                    _catalogRecommendedProducts.value = emptyList()
                }
            }
        }
    }

    fun loadRecommendedProducts(productId: String) {
        val isSameProduct = requestedRecommendationsFor == productId
        requestedRecommendationsFor = productId
        if (!isSameProduct || productId.isBlank()) {
            _recommendedProducts.value = emptyList()
        }
        if (productId.isBlank()) return
        viewModelScope.launch {
            try {
                val result = repository.getRecommendedProducts(productId)
                    .filter { it.productId() != productId }
                val modelVersion = repository.getRecommendationModelVersion("detail")
                if (requestedRecommendationsFor == productId) {
                    _recommendedProducts.value = result
                    runCatching {
                        repository.recordLearningEvents(result.mapIndexed { index, item ->
                            mapOf(
                                "eventType" to "recommendation_impression",
                                "productId" to item.productId(),
                                "placement" to "detail",
                                "source" to "recommendation",
                                "position" to index,
                                "modelVersion" to modelVersion
                            )
                        })
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        MonitorErrores.registrarAdvertencia(
                            "EleganLearningEvents",
                            "No se pudieron registrar las impresiones de recomendaciones.",
                            error
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestedRecommendationsFor == productId) {
                    _recommendedProducts.value = emptyList()
                }
                MonitorErrores.registrarAdvertencia(
                    "EleganCatalog",
                    "No se pudieron cargar los productos recomendados desde el backend.",
                    e
                )
            }
        }
    }

    fun selectProduct(product: Product) {
        _selectedProduct.value = product
        val productId = product.productId()
        if (productId.isNotBlank()) {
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
        viewModelScope.launch {
            try {
                val remoteProduct = repository.getProductById(cleanId)
                if (remoteProduct != null) {
                    _selectedProduct.value = remoteProduct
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
        _recommendedProducts.value = emptyList()
    }
}
