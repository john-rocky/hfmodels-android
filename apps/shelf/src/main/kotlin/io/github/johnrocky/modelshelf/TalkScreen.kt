package io.github.johnrocky.modelshelf

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.ai.edge.litertlm.Contents
import io.github.johnrocky.hfmodels.litertlm.ChatSession
import io.github.johnrocky.hfmodels.litertlm.GenerationOptions
import io.github.johnrocky.hfmodels.litertlm.text

suspend fun streamTalk(
    session: ChatSession,
    question: String,
    thinkFirst: Boolean,
    onChunk: (reasoning: String, answer: String) -> Unit,
) {
    session.stream(Contents.of(question), GenerationOptions(enableThinking = thinkFirst)).collect {
        onChunk(it.channels["thought"].orEmpty(), it.text)
    }
}

@Composable
fun TalkScreen(conversation: Conversation, storage: Storage, actions: Actions) {
    TaskHeading(Task.Talk)
    if (conversation.turns.isEmpty()) {
        Column {
            for ((index, question) in talkExamples.withIndex()) {
                Hairline()
                Text(
                    question,
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { actions.draft(Task.Talk, question) }
                        .testTag("talk_example_$index").padding(vertical = 11.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
    ConversationBody(Task.Talk, conversation, storage, actions)
}
