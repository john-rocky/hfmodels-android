package io.github.johnrocky.modelshelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

val Conversation.busy: Boolean get() = turns.lastOrNull()?.phase in
    listOf(TurnPhase.Loading, TurnPhase.Thinking, TurnPhase.Answering)

@Composable
fun TaskHeading(task: Task) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(task.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
        Quiet(task.modelName)
    }
}

@Composable
fun ConversationBody(task: Task, conversation: Conversation, storage: Storage, actions: Actions) {
    if (storage.downloading || storage.deleting || storage.problem != null) {
        StorageStatus(storage, task, actions, showIdle = false)
    }
    conversation.problem?.let { ProblemText(it) }
    if (conversation.turns.isNotEmpty()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            for ((index, turn) in conversation.turns.withIndex()) {
                androidx.compose.runtime.key(conversation.id, index) { TurnContent(turn, index) }
            }
        }
    }
}

@Composable
fun Composer(task: Task, conversation: Conversation, storage: Storage, actions: Actions) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        val focus = LocalFocusManager.current
        val label = if (task == Task.Talk || conversation.turns.isEmpty()) "Your question" else "Follow-up question"
        val question: @Composable (Modifier, Int) -> Unit = { modifier, lines ->
            OutlinedTextField(
                conversation.draft, { actions.draft(task, it) }, label = { Text(label) },
                modifier = modifier.testTag("question"),
                maxLines = lines, enabled = !conversation.busy,
            )
        }
        val controls: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Button(
                    onClick = { focus.clearFocus(); actions.send(task) },
                    enabled = conversation.draft.isNotBlank() && !conversation.busy && !storage.downloading &&
                        !storage.deleting && (task == Task.Talk || conversation.photo != null),
                    modifier = Modifier.testTag("ask"),
                    shape = ControlShape,
                ) { Text("Ask") }
                if (task == Task.Talk) ThinkFirst(conversation, actions.think)
            }
        }
        if (maxWidth >= 500.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                question(Modifier.weight(1f), 2)
                controls()
            }
        } else {
            Column {
                question(Modifier.fillMaxWidth(), 3)
                controls()
            }
        }
    }
}

@Composable
private fun ThinkFirst(conversation: Conversation, toggle: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier.heightIn(min = 48.dp).toggleable(
                value = conversation.thinkFirst, enabled = !conversation.busy, role = Role.Switch,
                onValueChange = toggle,
            ).testTag("think_first"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Think first", style = MaterialTheme.typography.bodyMedium)
            Switch(conversation.thinkFirst, onCheckedChange = null, enabled = !conversation.busy)
        }
        if (conversation.thinkFirst) Quiet("Slower. Better on harder questions.")
    }
}

@Composable
fun FlushTextButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick, modifier, contentPadding = PaddingValues(0.dp)) { Text(label) }
}

@Composable
fun QuestionBubble(value: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            value, modifier = Modifier.clip(CardShape).background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun TurnContent(turn: Turn, index: Int) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuestionBubble(turn.question)
        when (turn.phase) {
            TurnPhase.Loading -> Quiet("Loading the model…", Modifier.testTag("loading"))
            TurnPhase.Thinking -> Quiet("Thinking… ${turn.thoughtSeconds} s", Modifier.testTag("thinking"))
            TurnPhase.Answering -> if (turn.text.isEmpty()) Quiet("Waiting for the first token…")
            else -> Unit
        }
        if (turn.reasoning.isNotBlank() && turn.phase != TurnPhase.Thinking) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            TextButton(
                { expanded = !expanded },
                Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("Thought for ${turn.thoughtSeconds} s")
                val color = MaterialTheme.colorScheme.primary
                Canvas(Modifier.padding(start = 8.dp).size(12.dp)) {
                    val edge = size.height * if (expanded) .65f else .35f
                    val tip = size.height - edge
                    val middle = Offset(size.width / 2f, tip)
                    drawLine(color, Offset(0f, edge), middle, strokeWidth = 1.5.dp.toPx())
                    drawLine(color, middle, Offset(size.width, edge), strokeWidth = 1.5.dp.toPx())
                }
            }
            if (expanded) {
                SelectionContainer { Quiet(turn.reasoning) }
            }
        }
        if (turn.text.isNotBlank()) {
            SelectionContainer {
                MarkdownAnswer(turn.text, Modifier.testTag("answer_$index"))
            }
        }
        if (turn.reasoningOnly) {
            Text("The model used up its length while thinking. Ask for something shorter, or turn off Think first.",
                style = MaterialTheme.typography.bodyLarge)
        } else if (turn.phase == TurnPhase.Answered && turn.text.isBlank()) {
            Text("The model returned no answer. Try asking a shorter question.", style = MaterialTheme.typography.bodyLarge)
        }
        if (turn.phase == TurnPhase.Stopped) {
            Quiet("Stopped", Modifier.testTag("stopped").semantics { liveRegion = LiveRegionMode.Polite })
        }
        turn.problem?.let { ProblemText(it) }
        turn.timing?.let {
            val locale = LocalConfiguration.current.locales[0]
            val first = String.format(locale, "%.2f s to first token", it.firstSeconds)
            val rate = it.tokensPerSecond?.let { speed -> String.format(locale, "≈%.1f tok/s", speed) }
            Quiet(listOfNotNull(first, rate, it.backend).joinToString(" · "),
                Modifier.testTag("timing_$index").semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
fun ProblemText(problem: Problem) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("error"),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(problem.sentence, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        problem.code?.let { Quiet(it) }
    }
}
