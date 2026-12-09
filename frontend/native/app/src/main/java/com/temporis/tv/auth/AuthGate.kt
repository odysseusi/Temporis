package com.temporis.tv.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.tv.data.Api
import com.temporis.tv.data.ApiException
import com.temporis.tv.data.Prefs
import kotlinx.coroutines.launch

/**
 * 客户端启动门禁：先验证 /api/auth/me，未登录只显示登录页，登录后才能进入主界面。
 * 手机端允许注册（三行），TV 端只登录；管理员账号在服务端被拒绝，前端不做假判断。
 */
@Composable
fun AuthGate(
    tv: Boolean,
    content: @Composable (onLogout: () -> Unit) -> Unit,
) {
    var epoch by remember { mutableIntStateOf(0) }
    var state by remember(epoch) { mutableStateOf<AuthState>(AuthState.Checking) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(epoch) {
        state = try {
            val me = Api.me()
            if (me.role != "client") {
                AuthState.NeedLogin("管理员账号不能在客户端登录，请使用普通账号")
            } else {
                Prefs.profileId = me.profile_id.ifBlank { "p-kids" }
                Prefs.displayName = me.username
                AuthState.Ok(me.username)
            }
        } catch (e: ApiException) {
            if (e.code == 401) AuthState.NeedLogin(null)
            else AuthState.NeedLogin("连接后端失败（HTTP ${e.code}），请检查服务器地址")
        } catch (e: Exception) {
            AuthState.NeedLogin("连接后端失败：${e.message ?: "未知错误"}")
        }
    }

    when (val s = state) {
        AuthState.Checking -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color(0xFFE8623F))
        }

        is AuthState.NeedLogin -> LoginScreen(
            tv = tv,
            initialError = s.error,
            onDone = { epoch++ },
        )

        is AuthState.Ok -> {
            val onLogout: () -> Unit = {
                scope.launch {
                    runCatching { Api.logout() }
                    Prefs.clearSession()
                    epoch++
                }
            }
            content(onLogout)
        }
    }
}

private sealed interface AuthState {
    data object Checking : AuthState
    data class NeedLogin(val error: String?) : AuthState
    data class Ok(val username: String) : AuthState
}

@Composable
private fun LoginScreen(
    tv: Boolean,
    initialError: String?,
    onDone: () -> Unit,
) {
    var mode by remember { mutableStateOf("login") } // login | register
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(initialError) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val titleSize = if (tv) 30.sp else 24.sp
    val bodySize = if (tv) 18.sp else 14.sp

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFFF7E9DE)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = if (tv) 96.dp else 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 12.dp),
        ) {
            Text("Temporis", color = Color(0xFF2B211D), fontSize = titleSize)
            Text(
                if (tv) "请使用普通账号登录" else "登录后可查看自己的学习计划",
                color = Color(0xFF8A7164),
                fontSize = bodySize,
            )

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("账号", fontSize = bodySize) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("密码", fontSize = bodySize) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (!tv && mode == "register") {
                OutlinedTextField(
                    value = password2,
                    onValueChange = { password2 = it },
                    label = { Text("重新输入密码", fontSize = bodySize) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            error?.let { msg ->
                Text(msg, color = Color(0xFFD9482F), fontSize = bodySize)
            }

            Button(
                onClick = {
                    if (username.isBlank() || password.isBlank()) {
                        error = "请输入账号和密码"
                        return@Button
                    }
                    if (!tv && mode == "register" && password != password2) {
                        error = "两次输入的密码不一致"
                        return@Button
                    }
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val resp = if (!tv && mode == "register") {
                                Api.register(username.trim(), password, password2)
                            } else {
                                Api.login(username.trim(), password)
                            }
                            Prefs.profileId = resp.user.profile_id.ifBlank { "p-kids" }
                            Prefs.displayName = resp.user.username
                            onDone()
                        } catch (e: ApiException) {
                            error = detailOf(e.body) ?: "登录失败（HTTP ${e.code}）"
                        } catch (e: Exception) {
                            error = e.message ?: "登录失败"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (busy) "请稍候…" else if (!tv && mode == "register") "注 册" else "登 录",
                    fontSize = bodySize,
                )
            }

            if (!tv) {
                TextButton(onClick = {
                    mode = if (mode == "login") "register" else "login"
                    error = null
                }) {
                    Text(
                        if (mode == "login") "还没有账号？立即注册" else "已有账号？返回登录",
                        fontSize = bodySize,
                    )
                }
            }
        }
    }
}

/** 后端 4xx 返回 {"detail":"..."}，取出来直接显示，比 HTTP 码友好。 */
private fun detailOf(body: String): String? =
    Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
