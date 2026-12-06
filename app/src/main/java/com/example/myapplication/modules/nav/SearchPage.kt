package com.example.myapplication.modules.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.distance
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.OverlayScaffold
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RoundButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val MIN_QUERY_LENGTH = 3
private const val MAX_QUERY_LENGTH = 200

/** How long typing has to pause before a search is sent, so half-typed words aren't looked up. */
private const val TYPING_PAUSE_MS = 350L

/** What the last search came back with. */
private sealed interface SearchOutcome {
    /** Nothing has been searched for yet. */
    data object None : SearchOutcome
    data class Found(val query: String, val places: List<Place>) : SearchOutcome

    /** [message] says why, in a line or two for the rider. */
    data class Failed(val message: String) : SearchOutcome
}

/**
 * The full-screen "Where to?" page: type a place, pick a result and guidance
 * starts. With the field empty it lists the places navigated to before.
 */
@Composable
internal fun SearchPage(services: RideServices, engine: NavigationEngine) {
    val close = services.overlay::dismiss
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val recents by engine.recents.collectAsStateWithLifecycle()
    val units = services.settings.units
    // Where the rider was when the page opened; good enough for "how far is that".
    val origin = remember { services.location.fix.value?.point }

    var query by rememberSaveable { mutableStateOf("") }
    var outcome by remember { mutableStateOf<SearchOutcome>(SearchOutcome.None) }
    var searching by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) } // raised by "Try again"

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // Nobody types a place name this long; a pasted page of text would only be refused.
    val wanted = query.trim().take(MAX_QUERY_LENGTH)
    // Restarting on every change of the text cancels the search for the old text,
    // which also closes its connection: a late answer can never replace a newer one.
    LaunchedEffect(wanted, attempt) {
        if (wanted.length < MIN_QUERY_LENGTH) {
            outcome = SearchOutcome.None
            return@LaunchedEffect
        }
        delay(TYPING_PAUSE_MS)
        searching = true
        try {
            outcome = try {
                SearchOutcome.Found(wanted, engine.search(wanted))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchRefused) {
                // Reached, but turned away: the service is busy or limiting how often it is asked.
                SearchOutcome.Failed(
                    if (e.code == 429 || e.code >= 500) "Place search is busy right now.\nTry again in a moment."
                    else "Place search couldn't take that.\nTry other words.",
                )
            } catch (_: Exception) {
                SearchOutcome.Failed("Can't search right now.\nCheck your internet connection.")
            }
        } finally {
            searching = false
        }
    }

    fun choose(place: Place) {
        keyboard?.hide()
        engine.navigateTo(place)
        close()
    }

    OverlayScaffold(title = "Where to?", onClose = close) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(RideColors.SurfaceHigh)
                .padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlyphIcon(Glyph.Search, RideColors.Muted, Modifier.size(22.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                textStyle = TextStyle(color = RideColors.OnSurface, fontSize = 18.sp),
                cursorBrush = SolidColor(RideColors.Accent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Search,
                ),
                // Results arrive as you type; the key only puts the keyboard away to show more of them.
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                "Search a place or address",
                                color = RideColors.Muted,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                },
            )
            if (query.isNotEmpty()) {
                RoundButton(
                    Glyph.Close,
                    "Clear the search",
                    onClick = { query = "" },
                    size = 44.dp,
                    container = Color.Transparent,
                    content = RideColors.Muted,
                )
            }
        }

        // Always takes its 3 dp, so the list doesn't jump when a search starts.
        Box(Modifier.padding(horizontal = 28.dp).fillMaxWidth().height(3.dp)) {
            if (searching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxSize(),
                    color = RideColors.Accent,
                    trackColor = RideColors.Outline,
                )
            }
        }

        val found = outcome
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            when {
                wanted.length < MIN_QUERY_LENGTH -> {
                    if (recents.isEmpty()) {
                        item { Note("Type a place name or an address.\nYou can also press and hold a spot on the map.") }
                    } else {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModuleLabel("Recent", Modifier.weight(1f))
                                Text(
                                    "Clear",
                                    color = RideColors.Muted,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(22.dp))
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Forget recent destinations",
                                            onClick = engine::clearRecents,
                                        )
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                )
                            }
                        }
                        items(recents) { place -> PlaceRow(place, distanceText = null) { choose(place) } }
                    }
                }

                found is SearchOutcome.Failed -> item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Note(found.message)
                        Text(
                            "Try again",
                            color = Color.Black,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(RideColors.Accent)
                                .clickable(role = Role.Button) { attempt++ }
                                .padding(horizontal = 24.dp, vertical = 14.dp),
                        )
                    }
                }

                found is SearchOutcome.Found && found.places.isEmpty() && !searching ->
                    item { Note("No places found for “${found.query}”.\nCheck the spelling or add the town.") }

                found is SearchOutcome.Found -> {
                    items(found.places) { place ->
                        val away = origin?.let { units.distance(distanceMeters(it, place.point)).toString() }
                        PlaceRow(place, distanceText = away) { choose(place) }
                    }
                    if (found.places.isNotEmpty()) {
                        item {
                            Text(
                                "Places from OpenStreetMap, found with Photon by komoot",
                                color = RideColors.Muted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One place: a result or a recent destination. A big target, as it may be tapped with a glove. */
@Composable
private fun PlaceRow(place: Place, distanceText: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(role = Role.Button, onClickLabel = "Navigate here", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(RideColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.Pin, RideColors.Accent, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                place.name,
                color = RideColors.OnSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (place.detail != null) {
                Text(place.detail, color = RideColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (distanceText != null) {
            Text(
                distanceText,
                color = RideColors.Muted,
                fontSize = 15.sp,
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** A quiet centred message for when there is no list to show. */
@Composable
private fun Note(text: String) {
    Text(
        text,
        color = RideColors.Muted,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
    )
}
