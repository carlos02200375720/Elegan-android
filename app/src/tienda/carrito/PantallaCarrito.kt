package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.CartItem
import com.example.ui.theme.EleganBurgundy
import com.example.ui.theme.EleganCharcoal
import com.example.ui.theme.EleganMuted
import kotlinx.coroutines.launch

@Composable
fun CarritoScreen(
    cartItems: List<CartItem>,
    cartError: String? = null,
    onRetrySync: () -> Unit = {},
    onUpdateQuantity: (String, Long) -> Unit,
    onRemoveItem: (String) -> Unit,
    onValidateCoupon: (String, List<String>, (Result<Map<String, Any?>>) -> Unit) -> Unit = { _, _, callback -> callback(Result.failure(IllegalStateException("Validación de cupones no disponible."))) },
    onCouponCodeApplied: (String) -> Unit = {},
    onNavigateToVerificasion: (Double, Double, Double, Double, List<String>) -> Unit,
    onExploreCatalog: () -> Unit,
    onBack: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    var couponCode by remember { mutableStateOf("") }
    var discountAmount by remember { mutableDoubleStateOf(0.0) }
    var isApplyingCoupon by remember { mutableStateOf(false) }
    var appliedCouponCode by remember { mutableStateOf("") }
    var selectedCartItemIds by remember { mutableStateOf(cartItems.map { it.id }.toSet()) }
    LaunchedEffect(cartItems.map { it.id }) {
        selectedCartItemIds = cartItems.map { it.id }.toSet()
    }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    fun showTopNotification(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(cartError) {
        if (!cartError.isNullOrBlank()) {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(cartError)
        }
    }

    val selectedCartItems = cartItems.filter { it.id in selectedCartItemIds }
    val subtotal by remember(selectedCartItems) {
        derivedStateOf { selectedCartItems.sumOf { it.price * it.quantity } }
    }

    LaunchedEffect(subtotal) {
        if (appliedCouponCode.isNotBlank()) {
            couponCode = ""
            discountAmount = 0.0
            appliedCouponCode = ""
            onCouponCodeApplied("")
        }
    }

    val shippingCost by remember(selectedCartItems) {
        derivedStateOf { selectedCartItems.sumOf { it.shippingPrice } }
    }
    val total by remember(subtotal, discountAmount, shippingCost) {
        derivedStateOf { (subtotal - discountAmount + shippingCost).coerceAtLeast(0.0) }
    }
    val totalItems by remember(selectedCartItems) {
        derivedStateOf { selectedCartItems.sumOf { it.quantity } }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                CabeceraCarrito(
                    totalItems = totalItems,
                    onBack = onBack
                )
            },
            bottomBar = {
                if (cartItems.isNotEmpty()) {
                    BarraInferiorTotalCarrito(
                        total = total,
                        onContinue = {
                            if (selectedCartItems.isEmpty()) {
                                showTopNotification("Selecciona al menos un producto para continuar.")
                            } else {
                                onNavigateToVerificasion(subtotal, discountAmount, shippingCost, total, selectedCartItems.map { it.id })
                            }
                        }
                    )
                }
            },
            containerColor = Color.White
        ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            val isUltraCompact = maxWidth < 330.dp
            val isCompact = maxWidth < 360.dp
            val isWide = maxWidth >= 600.dp
            val horizontalPad = when {
                isUltraCompact -> 10.dp
                isCompact -> 12.dp
                isWide -> 24.dp
                else -> 16.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) {
                if (!cartError.isNullOrBlank()) {
                    Card(
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF0F0)),
                        border = BorderStroke(1.dp, Color(0xFFFFCCCC)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPad, vertical = 6.dp)
                            .testTag("cart_sync_error_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color(0xFFD32F2F),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = cartError,
                                color = Color(0xFFD32F2F),
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRetrySync) {
                                Text(
                                    text = "Reintentar",
                                    color = Color(0xFFD32F2F),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.5.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (cartItems.isEmpty()) {
                    EstadoVacioCarrito(
                        isCompact = isCompact,
                        onExploreCatalog = onExploreCatalog
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cart_items_list"),
                        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isCompact) 8.dp else 12.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = selectedCartItemIds.size == cartItems.size,
                                    onCheckedChange = { checked ->
                                        selectedCartItemIds = if (checked) cartItems.map { it.id }.toSet() else emptySet()
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = EleganBurgundy,
                                        uncheckedColor = EleganMuted,
                                        checkmarkColor = Color.White
                                    )
                                )
                                Text(
                                    text = "Seleccionar todos (${selectedCartItemIds.size}/${cartItems.size})",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = if (isUltraCompact) 14.sp else 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        itemsIndexed(cartItems, key = { _, item -> item.id }) { index, item ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                CartItemRow(
                                    item = item,
                                    isSelected = item.id in selectedCartItemIds,
                                    onSelectedChange = { checked ->
                                        selectedCartItemIds = if (checked) {
                                            selectedCartItemIds + item.id
                                        } else {
                                            selectedCartItemIds - item.id
                                        }
                                    },
                                    onIncrease = { onUpdateQuantity(item.id, item.quantity + 1) },
                                    onDecrease = {
                                        if (item.quantity > 1) {
                                            onUpdateQuantity(item.id, item.quantity - 1)
                                        } else {
                                            onRemoveItem(item.id)
                                        }
                                    },
                                    onRemove = { onRemoveItem(item.id) }
                                )
                                if (index < cartItems.lastIndex) {
                                    HorizontalDivider(
                                        color = Color(0xFFF0EAE4),
                                        modifier = Modifier.padding(
                                            horizontal = when {
                                                isUltraCompact -> 10.dp
                                                isCompact -> 12.dp
                                                else -> 16.dp
                                            }
                                        )
                                    )
                                }
                            }
                        }

                        item {
                            TarjetaCuponCarrito(
                                couponCode = couponCode,
                                onCouponCodeChange = {
                                    couponCode = it
                                    discountAmount = 0.0
                                    appliedCouponCode = ""
                                    onCouponCodeApplied("")
                                },
                                discountAmount = discountAmount,
                                isApplying = isApplyingCoupon,
                                isCompact = isCompact,
                                onApplyCoupon = {
                                    if (couponCode.isBlank()) {
                                        showTopNotification("Escribe un código de cupón.")
                                    } else {
                                        isApplyingCoupon = true
                                        onValidateCoupon(couponCode, selectedCartItems.map { it.id }) { result ->
                                            isApplyingCoupon = false
                                            result.onSuccess { response ->
                                                val amount = (response["discountAmountDOP"] as? Number)?.toDouble()
                                                    ?: (response["discountAmountDOP"] as? String)?.toDoubleOrNull()
                                                    ?: 0.0
                                                if (response["valid"] == true && amount > 0.0) {
                                                    discountAmount = amount.coerceAtMost(subtotal)
                                                    appliedCouponCode = (response["code"] as? String).orEmpty()
                                                    onCouponCodeApplied(appliedCouponCode)
                                                    showTopNotification("Cupón ${appliedCouponCode} aplicado correctamente.")
                                                } else {
                                                    discountAmount = 0.0
                                                    appliedCouponCode = ""
                                                    onCouponCodeApplied("")
                                                    showTopNotification("El servidor no pudo validar este cupón.")
                                                }
                                            }.onFailure { error ->
                                                discountAmount = 0.0
                                                appliedCouponCode = ""
                                                onCouponCodeApplied("")
                                                showTopNotification(error.localizedMessage ?: "Cupón inválido o inactivo.")
                                            }
                                        }
                                    }
                                }
                            )
                        }

                        item {
                            TarjetaResumenPedidoCarrito(
                                subtotal = subtotal,
                                discountAmount = discountAmount,
                                shippingCost = shippingCost,
                                total = total,
                                isCompact = isCompact,
                                appliedCouponCode = appliedCouponCode
                            )
                        }

                        item { Spacer(modifier = Modifier.height(24.dp)) }
                    }
                }
            }
        }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp, end = 12.dp)
                .widthIn(max = 640.dp)
                .testTag("cart_top_notification_host")
        ) { snackbarData ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EleganCharcoal,
                shadowElevation = 8.dp,
                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cart_top_notification_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = snackbarData.visuals.message,
                        color = Color.White,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp)
                    )
                    IconButton(
                        onClick = { snackbarData.dismiss() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("cart_top_notification_dismiss_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cart_dismiss_notification_cd),
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
