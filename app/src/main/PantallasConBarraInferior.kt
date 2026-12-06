package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import coil.imageLoader
import com.example.data.media.ConfiguracionCacheImagenesCoil
import com.example.data.model.AnnouncementDestination
import com.example.data.model.Product
import com.example.data.model.announcementDestination
import com.example.data.model.esUrlDeVideo
import com.example.data.model.productColors
import com.example.data.model.productId
import com.example.data.model.productImageUrl
import com.example.data.model.productSizes
import com.example.ui.CatalogoScreen
import com.example.ui.InicioScreen
import com.example.ui.PerfilScreen
import com.example.ui.viewmodel.CarritoYPedidosViewModel
import com.example.ui.viewmodel.CatalogoViewModel
import com.example.ui.viewmodel.InteraccionesViewModel
import com.example.ui.viewmodel.PerfilYSoporteViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
private fun ContenedorConBarraInferior(
    currentRoute: RutaApp,
    cartItemCount: Long,
    aplicarStatusBarPadding: Boolean,
    onNavigateToInicio: () -> Unit,
    onNavigateToCatalogo: () -> Unit,
    onNavigateToCarrito: () -> Unit,
    onNavigateToChats: () -> Unit,
    onNavigateToPerfil: () -> Unit,
    content: @Composable () -> Unit
) {
    val topAndHorizontalInsets = ScaffoldDefaults.contentWindowInsets
        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .consumeWindowInsets(WindowInsets.navigationBars)
                .consumeWindowInsets(PaddingValues(bottom = 55.dp))
                .then(
                    if (aplicarStatusBarPadding) {
                        Modifier.windowInsetsPadding(topAndHorizontalInsets)
                    } else {
                        Modifier
                    }
                )
        ) {
            content()
        }
        EleganBottomBar(
            currentRoute = currentRoute,
            cartItemCount = cartItemCount,
            onNavigateToInicio = onNavigateToInicio,
            onNavigateToCatalogo = onNavigateToCatalogo,
            onNavigateToCarrito = onNavigateToCarrito,
            onNavigateToChats = onNavigateToChats,
            onNavigateToPerfil = onNavigateToPerfil
        )
    }
}

internal fun NavGraphBuilder.registrarRutasConBarraInferior(
    catalogoViewModel: CatalogoViewModel,
    interaccionesViewModel: InteraccionesViewModel,
    carritoYPedidosViewModel: CarritoYPedidosViewModel,
    perfilYSoporteViewModel: PerfilYSoporteViewModel,
    pagedFeedProducts: LazyPagingItems<Product>,
    pagedCatalogProducts: LazyPagingItems<Product>,
    isCatalogPagingFreshProvider: () -> Boolean = { true },
    totalCartCountProvider: () -> Long,
    isAuthenticated: Boolean,
    onRequireAuth: (String, () -> Unit) -> Unit,
    onNavigateTo: (RutaApp) -> Unit,
    onNavigateToCatalogoTab: () -> Unit,
    requestedProfileSection: () -> String?,
    onProfileSectionConsumed: () -> Unit,
    onSignOut: () -> Unit,
    onInicioListo: () -> Unit = {}
) {
    composable<RutaApp.Inicio> {
        val context = LocalContext.current
        val announcements by catalogoViewModel.announcements.collectAsStateWithLifecycle()
        val categories by catalogoViewModel.categories.collectAsStateWithLifecycle()
        val initialCategoriesResolved by catalogoViewModel.initialCategoriesResolved.collectAsStateWithLifecycle()
        val initialAnnouncementsResolved by catalogoViewModel.initialAnnouncementsResolved.collectAsStateWithLifecycle()
        val initialHomeRecommendationsResolved by catalogoViewModel.initialHomeRecommendationsResolved.collectAsStateWithLifecycle()
        val isLoadingProducts by catalogoViewModel.isLoadingProducts.collectAsStateWithLifecycle()
        val productsError by catalogoViewModel.productsError.collectAsStateWithLifecycle()
        val userProfile by perfilYSoporteViewModel.userProfile.collectAsStateWithLifecycle()
        val sessionUser by perfilYSoporteViewModel.sessionUser.collectAsStateWithLifecycle()
        val savedProductIds by interaccionesViewModel.savedProductIds.collectAsStateWithLifecycle()
        val publicationStats by interaccionesViewModel.publicationStats.collectAsStateWithLifecycle()
        val likedPublicationIds by interaccionesViewModel.likedPublicationIds.collectAsStateWithLifecycle()
        val publicationComments by interaccionesViewModel.publicationComments.collectAsStateWithLifecycle()
        val homeRecommendedProducts by catalogoViewModel.homeRecommendedProducts.collectAsStateWithLifecycle()
        val catalogRecommendedProducts by catalogoViewModel.catalogRecommendedProducts.collectAsStateWithLifecycle()

        var lastHomeAuthIdentity by remember {
            mutableStateOf(isAuthenticated to sessionUser?.effectiveId)
        }
        LaunchedEffect(isAuthenticated, sessionUser?.effectiveId) {
            val currentIdentity = isAuthenticated to sessionUser?.effectiveId
            val authIdentityChanged = lastHomeAuthIdentity != currentIdentity
            lastHomeAuthIdentity = currentIdentity
            if (authIdentityChanged) {
                catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = false)
                catalogoViewModel.loadHomeRecommendations(
                    refreshPagedFeed = true,
                    forceRefresh = true
                )
                catalogoViewModel.loadCatalogRecommendations(
                    category = null,
                    refreshPagedCatalog = false,
                    forceRefresh = true
                )
            } else {
                catalogoViewModel.loadHomeRecommendations(
                    refreshPagedFeed = false,
                    forceRefresh = false
                )
            }
        }

        val homeLifecycleOwner = LocalLifecycleOwner.current
        var homeInitialResumeHandled by remember { mutableStateOf(false) }
        DisposableEffect(homeLifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (homeInitialResumeHandled) {
                        catalogoViewModel.refreshPersonalizedHomeFeed()
                    } else {
                        homeInitialResumeHandled = true
                    }
                }
            }
            homeLifecycleOwner.lifecycle.addObserver(observer)
            onDispose { homeLifecycleOwner.lifecycle.removeObserver(observer) }
        }

        var hasReportedInicioReady by remember { mutableStateOf(false) }
        var hasSeenRefreshLoading by remember { mutableStateOf(false) }
        var allowMetadataBypass by remember { mutableStateOf(false) }
        var allowCachedProductsBypass by remember { mutableStateOf(false) }

        val combinedRefresh = pagedFeedProducts.loadState.refresh
        val sourceRefresh = pagedFeedProducts.loadState.source.refresh
        val mediatorRefresh = pagedFeedProducts.loadState.mediator?.refresh
        val loadedItemCount = pagedFeedProducts.itemCount

        LaunchedEffect(combinedRefresh, sourceRefresh, mediatorRefresh) {
            if (
                combinedRefresh is LoadState.Loading ||
                sourceRefresh is LoadState.Loading ||
                mediatorRefresh is LoadState.Loading
            ) {
                hasSeenRefreshLoading = true
            }
        }

        val feedInitiallyReady = estaFeedInicialListo(
            itemCount = loadedItemCount,
            combinedRefresh = combinedRefresh,
            sourceRefresh = sourceRefresh,
            mediatorRefresh = mediatorRefresh,
            hasSeenRefreshLoading = hasSeenRefreshLoading
        )
        val metadataReady = initialCategoriesResolved &&
            initialAnnouncementsResolved &&
            initialHomeRecommendationsResolved

        // Si los productos ya terminaron de cargar, no demorar demasiado por anuncios o categorías lentas.
        LaunchedEffect(feedInitiallyReady, metadataReady) {
            if (feedInitiallyReady && !metadataReady && !allowMetadataBypass) {
                delay(2_500L)
                allowMetadataBypass = true
            }
        }

        // Si ya existen productos cargados en memoria y el refresco tarda, liberar tras 3.5s.
        LaunchedEffect(loadedItemCount > 0, feedInitiallyReady) {
            if (loadedItemCount > 0 && !feedInitiallyReady && !allowCachedProductsBypass) {
                delay(3_500L)
                allowCachedProductsBypass = true
            }
        }

        val readyToReleaseSplash = (feedInitiallyReady && (metadataReady || allowMetadataBypass)) ||
            (loadedItemCount > 0 && allowCachedProductsBypass)

        LaunchedEffect(readyToReleaseSplash) {
            if (!readyToReleaseSplash || hasReportedInicioReady) return@LaunchedEffect
            val feedCoverUrls = pagedFeedProducts.itemSnapshotList.items
                .asSequence()
                .take(2)
                .map { it.productImageUrl() }
                .filter { it.isNotBlank() && !esUrlDeVideo(it) }
                .distinct()
                .toList()
            val recommendedThumbUrls = homeRecommendedProducts
                .asSequence()
                .take(3)
                .map { it.productImageUrl() }
                .filter { it.isNotBlank() && !esUrlDeVideo(it) }
                .distinct()
                .toList()
            if (feedCoverUrls.isNotEmpty() || recommendedThumbUrls.isNotEmpty()) {
                val imageLoader = context.imageLoader
                withTimeoutOrNull(1_200L) {
                    coroutineScope {
                        val feedJobs = feedCoverUrls.map { url ->
                            async {
                                runCatching {
                                    imageLoader.execute(
                                        ConfiguracionCacheImagenesCoil.peticionImagenPublicacion(
                                            context = context,
                                            imageUrl = url
                                        )
                                    )
                                }
                            }
                        }
                        val recommendedJobs = recommendedThumbUrls.map { url ->
                            async {
                                runCatching {
                                    imageLoader.execute(
                                        ConfiguracionCacheImagenesCoil.peticionMiniaturaProducto(
                                            context = context,
                                            imageUrl = url
                                        )
                                    )
                                }
                            }
                        }
                        (feedJobs + recommendedJobs).awaitAll()
                    }
                }
            }
            hasReportedInicioReady = true
            onInicioListo()
        }

        LaunchedEffect(catalogRecommendedProducts) {
            val imageLoader = context.imageLoader
            catalogRecommendedProducts
                .asSequence()
                .take(3)
                .map { it.productImageUrl() }
                .filter { it.isNotBlank() && !esUrlDeVideo(it) }
                .distinct()
                .forEach { url ->
                    imageLoader.enqueue(
                        ConfiguracionCacheImagenesCoil.peticionMiniaturaProducto(
                            context = context,
                            imageUrl = url
                        )
                    )
                }
        }

        val totalCartCount = totalCartCountProvider()

        ContenedorConBarraInferior(
            currentRoute = RutaApp.Inicio,
            cartItemCount = totalCartCount,
            aplicarStatusBarPadding = true,
            onNavigateToInicio = { onNavigateTo(RutaApp.Inicio) },
            onNavigateToCatalogo = onNavigateToCatalogoTab,
            onNavigateToCarrito = { onNavigateTo(RutaApp.Carrito) },
            onNavigateToChats = { onNavigateTo(RutaApp.Chats) },
            onNavigateToPerfil = { onNavigateTo(RutaApp.Perfil) }
        ) {
            InicioScreen(
                featuredProducts = homeRecommendedProducts,
                recommendedProducts = homeRecommendedProducts,
                categories = categories,
                announcements = announcements,
                userProfile = userProfile,
                currentUserId = sessionUser?.effectiveId.orEmpty(),
                sessionUserName = sessionUser?.name.orEmpty(),
                sessionUserEmail = sessionUser?.email.orEmpty(),
                cartItemCount = totalCartCount,
                savedProductIds = savedProductIds,
                publicationStats = publicationStats,
                likedPublicationIds = likedPublicationIds,
                publicationComments = publicationComments,
                isAuthenticated = isAuthenticated,
                onRequireAuth = onRequireAuth,
                onToggleLike = { id, onResult ->
                    onRequireAuth("Regístrate para dar me gusta a tus publicaciones favoritas.") {
                        interaccionesViewModel.togglePublicationLike(id, onResult)
                    }
                },
                onOpenComments = interaccionesViewModel::openPublicationComments,
                onSubmitComment = { productId, displayName, text, onResult ->
                    onRequireAuth("Regístrate para comentar en las publicaciones.") {
                        interaccionesViewModel.addPublicationComment(productId, displayName, text, onResult)
                    }
                },
                onReportComment = { commentId, onResult ->
                    onRequireAuth("Inicia sesión para reportar comentarios.") {
                        interaccionesViewModel.reportPublicationComment(commentId, onResult = onResult)
                    }
                },
                onBlockUser = { userId, onResult ->
                    onRequireAuth("Inicia sesión para bloquear usuarios.") {
                        interaccionesViewModel.blockUser(userId, onResult)
                    }
                },
                onRecordShare = { productId, onResult ->
                    interaccionesViewModel.recordPublicationShare(productId, onResult)
                },
                onToggleSaveProduct = { id, onResult ->
                    onRequireAuth("Regístrate para guardar publicaciones en tu perfil.") {
                        interaccionesViewModel.toggleSaveProduct(id, onResult)
                    }
                },
                onNavigateToCatalogo = { cat ->
                    catalogoViewModel.setCategory(cat)
                    onNavigateTo(RutaApp.Catalogo)
                },
                onAnnouncementClick = { announcement ->
                    when (val destination = announcement.announcementDestination()) {
                        is AnnouncementDestination.Product -> {
                            catalogoViewModel.selectProductById(
                                productId = destination.productId,
                                onFound = { onNavigateTo(RutaApp.Producto(destination.productId)) },
                                onNotFound = {
                                    catalogoViewModel.setCategory(null)
                                    onNavigateTo(RutaApp.Catalogo)
                                }
                            )
                        }
                        is AnnouncementDestination.Category -> {
                            val resolvedCategoryId = categories
                                .firstOrNull { it.id == destination.categoryId }?.id
                                ?: categories.firstOrNull {
                                    it.id.equals(destination.categoryId, ignoreCase = true)
                                }?.id
                                ?: destination.categoryId
                            catalogoViewModel.setCategory(resolvedCategoryId)
                            onNavigateTo(RutaApp.Catalogo)
                        }
                        AnnouncementDestination.None -> {
                            catalogoViewModel.setCategory(null)
                            onNavigateTo(RutaApp.Catalogo)
                        }
                    }
                },
                onNavigateToProduct = { prod ->
                    catalogoViewModel.recordRecommendationClick(prod.productId(), "home")
                    catalogoViewModel.selectProduct(prod)
                    onNavigateTo(RutaApp.Producto(prod.productId()))
                },
                onRecommendedProductClick = { prod ->
                    catalogoViewModel.recordRecommendationClick(prod.productId(), "home")
                    catalogoViewModel.selectProduct(prod)
                    onNavigateTo(RutaApp.Producto(prod.productId()))
                },
                onRecommendationImpression = { prod ->
                    catalogoViewModel.recordRecommendationImpression(prod.productId(), "home")
                },
                onNavigateToMenu = { onNavigateTo(RutaApp.Categoria) },
                onNavigateToCategoryMenu = { onNavigateTo(RutaApp.Categoria) },
                onNavigateToChats = { onNavigateTo(RutaApp.Chats) },
                onNavigateToCart = { onNavigateTo(RutaApp.Carrito) },
                isLoadingProducts = isLoadingProducts,
                productsError = productsError,
                onRefreshProducts = {
                    pagedFeedProducts.refresh()
                    catalogoViewModel.refreshCategories()
                    catalogoViewModel.loadHomeRecommendations(forceRefresh = true)
                },
                onVisibleProductsChanged = { ids ->
                    interaccionesViewModel.onVisibleProductsChanged(ids, placement = "home")
                    ids.forEach { catalogoViewModel.recordRecommendationImpression(it, "home") }
                },
                pagedProducts = pagedFeedProducts
            )
        }
    }

    composable<RutaApp.Catalogo> {
        val categories by catalogoViewModel.categories.collectAsStateWithLifecycle()
        val categoryTitleById by catalogoViewModel.categoryTitleById.collectAsStateWithLifecycle()
        val selectedCategory by catalogoViewModel.selectedCategory.collectAsStateWithLifecycle()
        val searchQuery by catalogoViewModel.searchQuery.collectAsStateWithLifecycle()
        val isLoadingProducts by catalogoViewModel.isLoadingProducts.collectAsStateWithLifecycle()
        val productsError by catalogoViewModel.productsError.collectAsStateWithLifecycle()
        val savedProductIds by interaccionesViewModel.savedProductIds.collectAsStateWithLifecycle()
        val sessionUser by perfilYSoporteViewModel.sessionUser.collectAsStateWithLifecycle()
        val catalogRecommendedProducts by catalogoViewModel.catalogRecommendedProducts.collectAsStateWithLifecycle()

        var lastCatalogAuthIdentity by remember {
            mutableStateOf(isAuthenticated to sessionUser?.effectiveId)
        }
        LaunchedEffect(selectedCategory, isAuthenticated, sessionUser?.effectiveId) {
            val currentIdentity = isAuthenticated to sessionUser?.effectiveId
            val authChanged = lastCatalogAuthIdentity != currentIdentity
            lastCatalogAuthIdentity = currentIdentity
            if (authChanged) {
                catalogoViewModel.clearPersonalizationCaches(resetInitialResolution = false)
            }
            catalogoViewModel.loadCatalogRecommendations(
                category = selectedCategory,
                refreshPagedCatalog = authChanged,
                forceRefresh = authChanged
            )
        }

        val catalogLifecycleOwner = LocalLifecycleOwner.current
        var catalogInitialResumeHandled by remember { mutableStateOf(false) }
        DisposableEffect(catalogLifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (catalogInitialResumeHandled) {
                        catalogoViewModel.refreshPersonalizedCatalogFeed()
                    } else {
                        catalogInitialResumeHandled = true
                    }
                }
            }
            catalogLifecycleOwner.lifecycle.addObserver(observer)
            onDispose { catalogLifecycleOwner.lifecycle.removeObserver(observer) }
        }

        val totalCartCount = totalCartCountProvider()

        ContenedorConBarraInferior(
            currentRoute = RutaApp.Catalogo,
            cartItemCount = totalCartCount,
            aplicarStatusBarPadding = true,
            onNavigateToInicio = { onNavigateTo(RutaApp.Inicio) },
            onNavigateToCatalogo = onNavigateToCatalogoTab,
            onNavigateToCarrito = { onNavigateTo(RutaApp.Carrito) },
            onNavigateToChats = { onNavigateTo(RutaApp.Chats) },
            onNavigateToPerfil = { onNavigateTo(RutaApp.Perfil) }
        ) {
            CatalogoScreen(
                products = catalogRecommendedProducts,
                recommendedProducts = catalogRecommendedProducts,
                categories = categories,
                categoryTitleById = categoryTitleById,
                selectedCategory = selectedCategory,
                onCategoryChange = { catalogoViewModel.setCategory(it) },
                onNavigateToMenu = { onNavigateTo(RutaApp.Categoria) },
                onProductClick = { prod ->
                    catalogoViewModel.recordRecommendationClick(prod.productId(), "catalog")
                    catalogoViewModel.selectProduct(prod)
                    onNavigateTo(RutaApp.Producto(prod.productId()))
                },
                onRecommendedProductClick = { prod ->
                    catalogoViewModel.recordRecommendationClick(prod.productId(), "catalog")
                    catalogoViewModel.selectProduct(prod)
                    onNavigateTo(RutaApp.Producto(prod.productId()))
                },
                onRecommendationImpression = { prod ->
                    catalogoViewModel.recordRecommendationImpression(prod.productId(), "catalog")
                },
                onVisibleProductsChanged = { ids ->
                    interaccionesViewModel.onVisibleProductsChanged(ids, placement = "catalog")
                    ids.forEach { catalogoViewModel.recordRecommendationImpression(it, "catalog") }
                },
                onQuickAddToCart = { prod ->
                    onRequireAuth("Regístrate para agregar productos a tu carrito.") {
                        val defaultSize = prod.productSizes().firstOrNull() ?: "Estándar"
                        val defaultColor = prod.productColors().firstOrNull().orEmpty()
                        carritoYPedidosViewModel.addToCart(prod, defaultSize, 1L, defaultColor)
                    }
                },
                cartItemCount = totalCartCount,
                onNavigateToCart = { onNavigateTo(RutaApp.Carrito) },
                savedProductIds = savedProductIds,
                isAuthenticated = isAuthenticated,
                onRequireAuth = onRequireAuth,
                onToggleSaveProduct = { id ->
                    onRequireAuth("Regístrate para guardar prendas en tu colección.") {
                        interaccionesViewModel.toggleSaveProduct(id)
                    }
                },
                isLoadingProducts = isLoadingProducts,
                productsError = productsError,
                onRefreshProducts = {
                    pagedCatalogProducts.refresh()
                    catalogoViewModel.refreshCategories()
                    catalogoViewModel.loadCatalogRecommendations(
                        category = selectedCategory,
                        forceRefresh = true
                    )
                },
                pagedProducts = pagedCatalogProducts,
                isPagedProductsFresh = isCatalogPagingFreshProvider(),
                searchQuery = searchQuery,
                onSearchQueryChange = catalogoViewModel::setSearchQuery
            )
        }
    }

    composable<RutaApp.Perfil> {
        val products by catalogoViewModel.products.collectAsStateWithLifecycle()
        val orders by carritoYPedidosViewModel.orders.collectAsStateWithLifecycle()
        val hasMoreOrders by carritoYPedidosViewModel.hasMoreOrders.collectAsStateWithLifecycle()
        val isLoadingOrders by carritoYPedidosViewModel.isLoadingOrders.collectAsStateWithLifecycle()
        val ordersError by carritoYPedidosViewModel.ordersError.collectAsStateWithLifecycle()
        val isLoadingOlderOrders by carritoYPedidosViewModel.isLoadingOlderOrders.collectAsStateWithLifecycle()
        val olderOrdersError by carritoYPedidosViewModel.olderOrdersError.collectAsStateWithLifecycle()
        val userProfile by perfilYSoporteViewModel.userProfile.collectAsStateWithLifecycle()
        val profileLoadError by perfilYSoporteViewModel.profileLoadError.collectAsStateWithLifecycle()
        val sessionUser by perfilYSoporteViewModel.sessionUser.collectAsStateWithLifecycle()
        val savedProducts by interaccionesViewModel.savedProducts.collectAsStateWithLifecycle()
        val savedProductsLoadState by interaccionesViewModel.savedProductsLoadState.collectAsStateWithLifecycle()

        val totalCartCount = totalCartCountProvider()

        LaunchedEffect(Unit) {
            // Actualiza los datos privados al entrar al perfil para no mostrar
            // información antigua después de cambios realizados en otro dispositivo.
            perfilYSoporteViewModel.refreshUserProfile()
            interaccionesViewModel.refreshInteractions()
            carritoYPedidosViewModel.refreshOrders()
        }

        ContenedorConBarraInferior(
            currentRoute = RutaApp.Perfil,
            cartItemCount = totalCartCount,
            aplicarStatusBarPadding = false,
            onNavigateToInicio = { onNavigateTo(RutaApp.Inicio) },
            onNavigateToCatalogo = onNavigateToCatalogoTab,
            onNavigateToCarrito = { onNavigateTo(RutaApp.Carrito) },
            onNavigateToChats = { onNavigateTo(RutaApp.Chats) },
            onNavigateToPerfil = { onNavigateTo(RutaApp.Perfil) }
        ) {
            PerfilScreen(
                userProfile = userProfile,
                profileLoadError = profileLoadError,
                onRetryProfile = perfilYSoporteViewModel::refreshUserProfile,
                orders = orders,
                hasMoreOrders = hasMoreOrders,
                isLoadingOrders = isLoadingOrders,
                ordersError = ordersError,
                onRetryOrders = carritoYPedidosViewModel::refreshOrders,
                isLoadingOlderOrders = isLoadingOlderOrders,
                olderOrdersError = olderOrdersError,
                onLoadOlderOrders = carritoYPedidosViewModel::loadOlderOrders,
                onRetryPaymentProof = { orderId, uri, onResult ->
                    carritoYPedidosViewModel.uploadPaymentProof(orderId, uri, onResult)
                },
                savedProducts = savedProducts,
                isLoadingSavedProducts = savedProductsLoadState.isLoading || (isAuthenticated && !savedProductsLoadState.hasLoaded),
                savedProductsError = savedProductsLoadState.error,
                onRetrySavedProducts = interaccionesViewModel::refreshSavedProducts,
                catalogProducts = products,
                cartItemCount = totalCartCount,
                sessionUserName = sessionUser?.name.orEmpty(),
                sessionUserEmail = sessionUser?.email.orEmpty(),
                isAuthenticated = isAuthenticated,
                onRequireAuth = onRequireAuth,
                onNavigateToCart = { onNavigateTo(RutaApp.Carrito) },
                onProductClick = { prod ->
                    catalogoViewModel.selectProduct(prod)
                    onNavigateTo(RutaApp.Producto(prod.productId()))
                },
                onExploreClick = { onNavigateTo(RutaApp.Inicio) },
                onSaveProfile = { nm, em, ph, ad, ct, onResult ->
                    onRequireAuth("Regístrate para guardar tus datos de entrega.") {
                        perfilYSoporteViewModel.saveProfile(nm, em, ph, ad, ct, onResult)
                    }
                },
                onNavigateToChats = { onNavigateTo(RutaApp.Chats) },
                onNavigateToCategoryMenu = { onNavigateTo(RutaApp.Categoria) },
                requestedSection = requestedProfileSection(),
                onRequestedSectionConsumed = onProfileSectionConsumed
            )
        }
    }
}
