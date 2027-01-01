package org.nerogram.client

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleColorTest {
    @Test fun sentBubbleStaysDistinctWithIdenticalContainerAndChatColors() {
        for (theme in listOf(lightColorScheme(), darkColorScheme())) {
            for (i in 0..3) {
                val background = theme.chatBackground(i)
                val scheme = theme.copy(secondaryContainer = background, onSecondaryContainer = theme.onSurface)
                val bubble = scheme.sentBubble(i)
                assertTrue(colorContrast(background, bubble) >= 1.35f)
                assertTrue(colorContrast(scheme.onSecondaryContainer, bubble) >= 4.5f)
            }
        }
    }
}
