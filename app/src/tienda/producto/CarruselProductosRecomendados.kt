package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.CategoryItem
import com.example.data.model.Product
import com.example.data.model.productCategoryDisplayName
import com.example.data.model.productId
import com.example.ui.theme.EleganCharcoal

@Composable
fun CarruselProductosRecomendados(
    recommendedProducts: List<Product>,
    categories: List<CategoryItem>,
    savedProductIds: Set<String>,
    onProductClick: (Product) -> Unit,
    onRecommendationClick: ((Product) -> Unit)? = null,
    onRecommendationImpression: ((Product) -> Unit)? = null,
    onToggleSaveProduct: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (recommendedProducts.isEmpty()) return

    val listState = rememberLazyListState()
    val recommendedIdsKey = remember(recommendedProducts) {
        recommendedProducts.map { it.productId() }
    }
    val sentImpressions = remember(recommendedIdsKey) { mutableSetOf<String>() }
    var carouselOnScreen by remember { mutableStateOf(false) }
    val screenHeightPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }

    LaunchedEffect(listState, recommendedIdsKey, carouselOnScreen, onRecommendationImpression) {
        snapshotFlow {
            if (!carouselOnScreen) emptyList()
            else listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                recommendedProducts.getOrNull(info.index)?.let { product -> product to info.index }
            }
        }.collect { visibleItems ->
            visibleItems.forEach { (product, _) ->
                val productId = product.productId()
                if (productId.isNotBlank() && sentImpressions.add(productId)) {
                    onRecommendationImpression?.invoke(product)
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                carouselOnScreen = bounds.bottom > 0f && bounds.top < screenHeightPx
            }
            .testTag("recommended_products_section")
    ) {
        HorizontalDivider(
            color = Color(0xFFE5DDD5),
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.producto_recommended_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                color = EleganCharcoal
            ),
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))

        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("recommended_products_carousel")
        ) {
            items(
                items = recommendedProducts,
                key = { it.productId() }
            ) { item ->
                val prodId = item.productId()
                val isSaved = savedProductIds.contains(prodId)
                ProductGridCard(
                    product = item,
                    isSaved = isSaved,
                    onClick = { onRecommendationClick?.invoke(item) ?: onProductClick(item) },
                    onToggleSave = { onToggleSaveProduct(prodId, !isSaved) },
                    categoryLabel = item.productCategoryDisplayName(categories),
                    modifier = Modifier.width(168.dp),
                    cardTestTag = "recommended_item_$prodId",
                    saveTestTag = "recommended_save_$prodId"
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}
