package com.moim.app.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavBackStackEntry

/**
 * 화면 전환 애니메이션 (앱 전체 공통).
 * - 새 화면으로 갈 때: 새 화면이 오른쪽에서 밀려 들어오고, 이전 화면은 왼쪽으로 살짝 밀리며 흐려진다
 * - 뒤로 갈 때: 반대 방향
 * 이전 화면은 끝까지 밀지 않고 1/4만 밀어서 "뒤에 깔려 있다"는 느낌을 준다 (iOS·카카오톡 느낌).
 */
private const val DURATION_MS = 300
private val easing = FastOutSlowInEasing
private fun <T> anim() = tween<T>(DURATION_MS, easing = easing)

internal typealias MoimTransitionScope = AnimatedContentTransitionScope<NavBackStackEntry>

internal val moimEnter: MoimTransitionScope.() -> EnterTransition = {
    slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, anim()) + fadeIn(anim())
}

internal val moimExit: MoimTransitionScope.() -> ExitTransition = {
    slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Start, anim()) { it / 4 } + fadeOut(anim(), targetAlpha = 0.6f)
}

internal val moimPopEnter: MoimTransitionScope.() -> EnterTransition = {
    slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, anim()) { it / 4 } + fadeIn(anim(), initialAlpha = 0.6f)
}

internal val moimPopExit: MoimTransitionScope.() -> ExitTransition = {
    slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, anim()) + fadeOut(anim())
}
