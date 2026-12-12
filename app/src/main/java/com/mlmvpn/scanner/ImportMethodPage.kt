package com.mlmvpn.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.OpenVpnViewModel

@Composable
fun ImportMethodPage(
    vm: OpenVpnViewModel,
    bindAccountId: String?,
    onLaunchPicker: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var urlText by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("menu") } // "menu" or "url"

    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    Scaffold(
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth().height(56.dp),
                color = CardBg,
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "←",
                        fontSize = 26.sp,
                        color = Color.White,
                        modifier = Modifier
                            .clickable {
                                if (mode == "url") mode = "menu" else onBack()
                            }
                            .padding(10.dp)
                    )
                    Text(
                        text = stringResource(R.string.import_method_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                    FeatureInfoButton(
                        title = if (isFa) "افزودن پروفایل سرور OpenVPN" else "Import OpenVPN Profiles",
                        description = if (isFa) {
                            "می‌توانید فایل‌های پیکربندی .ovpn را مستقیم از حافظه گوشی انتخاب کنید یا لینک مستقیم https یک فایل پروفایل را وارد کرده تا برنامه آن را دانلود و به فهرست سرورها اضافه کند."
                        } else {
                            "Import .ovpn server profiles directly from device storage or download them from an HTTPS configuration link into your encrypted vault."
                        }
                    )
                }
            }
        },
        containerColor = Bg
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (mode == "menu") {
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onBack()
                        onLaunchPicker()
                    },
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("📁", fontSize = 24.sp)
                        Column {
                            Text(stringResource(R.string.import_from_file), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Select an .ovpn file from your device storage.", color = Muted, fontSize = 12.sp)
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        mode = "url"
                    },
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("🔗", fontSize = 24.sp)
                        Column {
                            Text(stringResource(R.string.import_from_url), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("Download and parse an .ovpn config from an https link.", color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = CardBg,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.import_from_url), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)

                        OutlinedTextField(
                            value = urlText,
                            onValueChange = { urlText = it },
                            label = { Text(stringResource(R.string.link_hint)) },
                            minLines = 2,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            enabled = urlText.isNotBlank(),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.importLink(urlText, bindAccountId)
                                urlText = ""
                                onBack()
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)
                        ) {
                            Text(stringResource(R.string.download_and_save), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
