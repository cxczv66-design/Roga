package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.model.GitHubDeviceFlowState
import com.example.model.PendingConfirmation
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun DestructiveConfirmationDialog(
    confirmation: PendingConfirmation,
    onResolve: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onResolve(false) },
        icon = {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(
                text = confirmation.title,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = confirmation.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (confirmation is PendingConfirmation.BulkDelete) {
                    confirmation.paths.forEach { p ->
                        Text(
                            text = "• $p",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onResolve(true) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text("تأكيد التنفيذ")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = { onResolve(false) }) {
                Text("إلغاء")
            }
        },
    )
}

@Composable
fun GitHubPatFallbackDialog(
    onDismiss: () -> Unit,
    onSubmitToken: (String) -> Unit,
) {
    var token by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ربط GitHub المباشر برمز مطوّر (PAT)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "ألصق GitHub Personal Access Token بصلاحيتي repo و user:email للربط المباشر الفوري مع GitHub API بدون أي وسيط.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("GitHub Token (ghp_...)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (token.isNotBlank()) {
                        onSubmitToken(token)
                        onDismiss()
                    }
                },
                enabled = token.isNotBlank(),
            ) {
                Text("تحقق وربط")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        },
    )
}

@Composable
fun GitHubDeviceFlowDialog(
    savedClientId: String,
    state: GitHubDeviceFlowState,
    onStartFlow: (String) -> Unit,
    onCancelFlow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var clientIdInput by remember(savedClientId) { mutableStateOf(savedClientId) }

    AlertDialog(
        onDismissRequest = {
            onCancelFlow()
            onDismiss()
        },
        title = { Text("ربط GitHub المباشر (Device Flow)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state) {
                    is GitHubDeviceFlowState.Idle,
                    is GitHubDeviceFlowState.Error -> {
                        Text(
                            text = "ربط OAuth رسمي مباشر من تطبيقك إلى GitHub بدون وسيط وبدون Client Secret. فعّل خيار Enable Device Flow في إعدادات GitHub OAuth App وأدخل الـ Client ID أدناه.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state is GitHubDeviceFlowState.Error) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    if (state.hint.isNotBlank()) {
                                        Text(
                                            text = state.hint,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("GitHub OAuth Client ID") },
                            placeholder = { Text("Ov23li...") },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(
                                textDirection = TextDirection.Ltr,
                                fontFamily = JetBrainsMonoFontFamily,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    GitHubDeviceFlowState.RequestingCode -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                            )
                            Text("جارٍ طلب رمز التفويض من GitHub...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    is GitHubDeviceFlowState.WaitingApproval -> {
                        Text(
                            text = "1. انسخ الرمز التالي وأدخله في صفحة GitHub:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = state.userCode,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    textDirection = TextDirection.Ltr,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(state.userCode))
                                runCatching {
                                    val intent = android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(state.verificationUri),
                                    )
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("نسخ الرمز وفتح GitHub")
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = state.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (state is GitHubDeviceFlowState.Idle || state is GitHubDeviceFlowState.Error) {
                Button(
                    onClick = { onStartFlow(clientIdInput) },
                    enabled = clientIdInput.isNotBlank(),
                ) {
                    Text("طلب الرمز")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onCancelFlow()
                    onDismiss()
                }
            ) {
                Text("إغلاق")
            }
        },
    )
}
