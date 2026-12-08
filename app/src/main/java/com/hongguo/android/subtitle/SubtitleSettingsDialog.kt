package com.hongguo.android.subtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hongguo.subengine.asr.OpenAiCompatibleAsrEngine
import com.hongguo.subengine.translation.TranslationApiFormat
import kotlin.math.roundToInt

private val SubAccent = Color(0xFFF08058)
private val SubCardBg = Color.White.copy(alpha = 0.06f)
private val SubBorder = Color.White.copy(alpha = 0.12f)

@Composable
internal fun SubtitleSettingsSheetContent(
    current: SubtitleSettings,
    statusSummary: String,
    onSave: (SubtitleSettings) -> Unit,
    onRetryCurrentEpisode: () -> Unit,
    onDismiss: () -> Unit,
) {
    var enabled by remember(current) { mutableStateOf(current.enabled) }
    var translateMetadata by remember(current) { mutableStateOf(current.translateMetadataEnabled) }
    var asrProvider by remember(current) { mutableStateOf(current.asrProviderId) }
    var asrBaseUrl by remember(current) { mutableStateOf(current.asrBaseUrl) }
    var asrApiKey by remember(current) { mutableStateOf(current.asrApiKey) }
    var asrModel by remember(current) { mutableStateOf(current.asrModel) }

    var llmProvider by remember(current) { mutableStateOf(current.llmProviderId) }
    var llmFormat by remember(current) { mutableStateOf(current.llmFormat) }
    var llmBaseUrl by remember(current) { mutableStateOf(current.llmBaseUrl) }
    var llmApiKey by remember(current) { mutableStateOf(current.llmApiKey) }
    var llmModel by remember(current) { mutableStateOf(current.llmModel) }

    var fontSizeSp by remember(current) { mutableFloatStateOf(current.fontSizeSp) }
    var backdropAlpha by remember(current) { mutableFloatStateOf(current.backdropAlpha) }
    var bottomOffset by remember(current) { mutableFloatStateOf(current.bottomOffsetPercent) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedBorderColor = SubAccent,
        unfocusedBorderColor = SubBorder,
        focusedLabelColor = SubAccent,
        unfocusedLabelColor = Color.White.copy(alpha = 0.65f),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Phụ đề tiếng Việt (AI)", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(statusSummary, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
            }
            Switch(
                checked = enabled,
                onCheckedChange = { enabled = it },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SubAccent),
            )
        }

        // ASR Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SubCardBg)
                .border(1.dp, SubBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("1. ASR (Nghe tiếng Trung + Timestamp)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetChip("Groq Turbo", selected = asrProvider == "groq") {
                    asrProvider = "groq"
                    asrBaseUrl = OpenAiCompatibleAsrEngine.GROQ_BASE_URL
                    asrModel = OpenAiCompatibleAsrEngine.GROQ_DEFAULT_MODEL
                }
                PresetChip("OpenAI Whisper", selected = asrProvider == "openai") {
                    asrProvider = "openai"
                    asrBaseUrl = OpenAiCompatibleAsrEngine.OPENAI_BASE_URL
                    asrModel = OpenAiCompatibleAsrEngine.OPENAI_DEFAULT_MODEL
                }
            }
            OutlinedTextField(
                value = asrBaseUrl,
                onValueChange = { asrBaseUrl = it },
                label = { Text("ASR Base URL") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = asrModel,
                onValueChange = { asrModel = it },
                label = { Text("ASR Model") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = asrApiKey,
                onValueChange = { asrApiKey = it },
                label = { Text("ASR API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // LLM Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SubCardBg)
                .border(1.dp, SubBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("2. LLM (Dịch Trung → Việt)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PresetChip("OpenAI", selected = llmProvider == "openai") {
                    llmProvider = "openai"
                    llmFormat = TranslationApiFormat.OPENAI_COMPATIBLE
                    llmBaseUrl = "https://api.openai.com/v1"
                    llmModel = "gpt-4o-mini"
                }
                PresetChip("DeepSeek", selected = llmProvider == "deepseek") {
                    llmProvider = "deepseek"
                    llmFormat = TranslationApiFormat.OPENAI_COMPATIBLE
                    llmBaseUrl = "https://api.deepseek.com/v1"
                    llmModel = "deepseek-chat"
                }
                PresetChip("Gemini", selected = llmProvider == "gemini") {
                    llmProvider = "gemini"
                    llmFormat = TranslationApiFormat.GEMINI
                    llmBaseUrl = "https://generativelanguage.googleapis.com/v1beta"
                    llmModel = "gemini-2.5-flash"
                }
                PresetChip("Claude", selected = llmProvider == "anthropic") {
                    llmProvider = "anthropic"
                    llmFormat = TranslationApiFormat.ANTHROPIC
                    llmBaseUrl = "https://api.anthropic.com/v1"
                    llmModel = "claude-3-5-haiku-latest"
                }
            }
            OutlinedTextField(
                value = llmBaseUrl,
                onValueChange = { llmBaseUrl = it },
                label = { Text("LLM Base URL (${llmFormat.name})") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = llmModel,
                onValueChange = { llmModel = it },
                label = { Text("LLM Model") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = llmApiKey,
                onValueChange = { llmApiKey = it },
                label = { Text("LLM API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Display Style Section
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SubCardBg)
                .border(1.dp, SubBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("3. Hiển thị & Che hardsub Trung", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text("Cỡ chữ: ${fontSizeSp.roundToInt()}sp", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
            Slider(value = fontSizeSp, onValueChange = { fontSizeSp = it }, valueRange = 12f..24f)

            Text("Độ mờ nền che sub Trung: ${(backdropAlpha * 100).roundToInt()}%", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
            Slider(value = backdropAlpha, onValueChange = { backdropAlpha = it }, valueRange = 0f..1f)

            Text("Vị trí từ đáy: ${(bottomOffset * 100).roundToInt()}% (hoặc kéo trực tiếp khung sub)", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
            Slider(value = bottomOffset, onValueChange = { bottomOffset = it }, valueRange = 0.01f..0.75f)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Dịch tiêu đề & mô tả phim", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                Switch(
                    checked = translateMetadata,
                    onCheckedChange = { translateMetadata = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = SubAccent),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val updated = SubtitleSettings(
                        enabled = true,
                        translateMetadataEnabled = translateMetadata,
                        asrProviderId = asrProvider,
                        asrBaseUrl = asrBaseUrl,
                        asrApiKey = asrApiKey,
                        asrModel = asrModel,
                        llmProviderId = llmProvider,
                        llmFormat = llmFormat,
                        llmBaseUrl = llmBaseUrl,
                        llmApiKey = llmApiKey,
                        llmModel = llmModel,
                        fontSizeSp = fontSizeSp,
                        backdropAlpha = backdropAlpha,
                        bottomOffsetPercent = bottomOffset,
                    )
                    onSave(updated)
                    onRetryCurrentEpisode()
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Dịch lại tập này", color = Color.White)
            }
            Button(
                onClick = {
                    val updated = SubtitleSettings(
                        enabled = enabled,
                        translateMetadataEnabled = translateMetadata,
                        asrProviderId = asrProvider,
                        asrBaseUrl = asrBaseUrl,
                        asrApiKey = asrApiKey,
                        asrModel = asrModel,
                        llmProviderId = llmProvider,
                        llmFormat = llmFormat,
                        llmBaseUrl = llmBaseUrl,
                        llmApiKey = llmApiKey,
                        llmModel = llmModel,
                        fontSizeSp = fontSizeSp,
                        backdropAlpha = backdropAlpha,
                        bottomOffsetPercent = bottomOffset,
                    )
                    onSave(updated)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = SubAccent),
                modifier = Modifier.weight(1f),
            ) {
                Text("Lưu", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
        fontSize = 11.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) SubAccent.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.08f))
            .border(1.dp, if (selected) SubAccent else SubBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
