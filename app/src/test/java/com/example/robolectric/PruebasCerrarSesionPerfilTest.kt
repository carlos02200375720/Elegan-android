package com.example

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.ui.PerfilScreen
import com.example.ui.theme.EleganTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasCerrarSesionPerfilTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `profile exposes sign out only to authenticated users and invokes callback`() {
        val authenticated = mutableStateOf(false)
        var signOutCalls = 0

        composeTestRule.setContent {
            EleganTheme {
                PerfilScreen(
                    userProfile = null,
                    orders = emptyList(),
                    isAuthenticated = authenticated.value,
                    onSaveProfile = { _, _, _, _, _, _ -> },
                    onNavigateToChats = {},
                    onSignOut = { signOutCalls++ }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("profile_sign_out_button").assertDoesNotExist()

        composeTestRule.runOnUiThread { authenticated.value = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("perfil_screen")
            .performScrollToNode(hasTestTag("profile_sign_out_button"))
        composeTestRule.onNodeWithTag("profile_sign_out_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, signOutCalls)
    }
}
