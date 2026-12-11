// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.huntingdog.R

// Cyberdeck theme pack (P6, layer 3): the animated launch screen. A Lottie
// vector animation of the cyberdeck dial — brass rings, tick marks, a
// rotating phosphor sweep, a pulsing blip, and the hound mark growing in —
// over the gunmetal background, with the app name below.
//
// The compositions (res/raw/lottie_launch_dial[_red].json) are GENERATED, not
// hand-written: ~/workspace/huntingdog/cyberdeck-theme/pr35-rework/gen-lottie.py
// (python-lottie) builds them from the repo's own ic_splash_hound vector, so
// the mark is the real logo, not an invention. 42 frames at 30fps = 1.4s,
// played once (iterations = 1), then HuntingDogApp cross-fades to the map
// screen — never indefinite, no video player on the launch path. The red
// variant is the same animation in the RedLight palette; the composition is
// picked from the current palette, so red-light mode renders red-on-dark.
//
// If a composition fails to load, LottieAnimation draws nothing and the
// wordmark + gunmetal background still show — the launch screen degrades to
// a static title, never a crash or a white screen.

@Composable
fun LaunchScreen(modifier: Modifier = Modifier) {
    val palette = LocalCyberdeckPalette.current
    val isRed = palette == CyberdeckPalettes.RedLight
    val composition by rememberLottieComposition(
        LottieCompositionSpec.RawRes(
            if (isRed) R.raw.lottie_launch_dial_red else R.raw.lottie_launch_dial
        )
    )
    val progress by animateLottieCompositionAsState(composition, iterations = 1)
    Box(
        modifier
            .fillMaxSize()
            .background(Color(palette.gunmetal)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LottieAnimation(
                composition = composition,
                progress = { progress },
                modifier = Modifier.size(180.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "HUNTING DOG",
                style = MaterialTheme.typography.headlineMedium,
                color = Color(palette.phosphor)
            )
            Text(
                "OFFLINE • FIELD READY",
                style = MaterialTheme.typography.labelMedium,
                color = Color(palette.onSurface).copy(alpha = 0.7f)
            )
        }
    }
}
