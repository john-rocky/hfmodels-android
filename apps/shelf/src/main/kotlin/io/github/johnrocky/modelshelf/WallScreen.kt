package io.github.johnrocky.modelshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun WallScreen(entries: List<WallEntry>, open: (WallEntry) -> Unit) {
    Text("What this phone can do", style = MaterialTheme.typography.displaySmall)
    entries.forEach { entry ->
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.fillMaxWidth().clip(CardShape)
                .clickable(role = Role.Button, onClickLabel = "Try ${entry.task.title}") { open(entry) }
                .testTag("wall_${entry.task.name.lowercase()}"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.fillMaxWidth().clip(CardShape).background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, CardShape)) {
                if (entry.photo != null) {
                    Box(Modifier.fillMaxWidth()) {
                        ExamplePhoto(entry.photo, Modifier.fillMaxWidth().align(Alignment.TopCenter).aspectRatio(1.32f))
                        Text(
                            entry.question, style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                            modifier = Modifier.align(Alignment.BottomEnd).fillMaxWidth(0.52f).padding(12.dp)
                                .clip(ControlShape).background(colors.surface).padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                } else {
                    Column(Modifier.padding(16.dp)) { QuestionBubble(entry.question) }
                }
                if (entry.answer.isNotBlank()) {
                    MarkdownAnswer(entry.answer, Modifier.padding(18.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val caption = if (entry.phone != null) {
                    "Recorded on a ${entry.phone}, ${entry.backend} · ${entry.task.modelName}"
                } else entry.task.modelName
                Quiet(caption, Modifier.weight(1f))
                Text("Try it →", color = colors.primary, fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
