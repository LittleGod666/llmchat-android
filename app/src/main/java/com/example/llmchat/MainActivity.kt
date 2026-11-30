package com.example.llmchat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.llmchat.ui.chat.ChatScreen
import com.example.llmchat.ui.compaction.CompactionBatchScreen
import com.example.llmchat.ui.compaction.CompactionTimelineScreen
import com.example.llmchat.ui.conversations.ConversationsScreen
import com.example.llmchat.ui.personas.PersonasScreen
import com.example.llmchat.ui.prompts.PromptsScreen
import com.example.llmchat.ui.providers.ProvidersScreen
import com.example.llmchat.ui.settings.SettingsScreen
import com.example.llmchat.ui.theme.LlmChatTheme
import dagger.hilt.android.AndroidEntryPoint

/**
 * 唯一 Activity：边缘到边缘 + Compose NavHost（路由与契约 §6 逐字一致）
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LlmChatTheme {
                LlmChatNavHost()
            }
        }
    }
}

/**
 * 导航图：契约 §6 的 8 条路由，navArgument 均为 Long 类型，startDestination = "conversations"
 */
@Composable
fun LlmChatNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = "conversations") {

        // 会话列表（T3）
        composable(route = "conversations") {
            ConversationsScreen(
                onOpenChat = { conversationId -> navController.navigate("chat/$conversationId") },
                onOpenProviders = { navController.navigate("providers") },
                onOpenPersonas = { navController.navigate("personas") },
                onOpenPrompts = { navController.navigate("prompts") },
                onOpenSettings = { navController.navigate("settings") },
                onOpenCompaction = { conversationId -> navController.navigate("compaction/$conversationId") }
            )
        }

        // 聊天页（T3）
        composable(
            route = "chat/{conversationId}",
            arguments = listOf(navArgument("conversationId") { type = NavType.LongType })
        ) { backStackEntry ->
            val conversationId = backStackEntry.arguments?.getLong("conversationId") ?: 0L
            ChatScreen(
                conversationId = conversationId,
                onBack = { navController.popBackStack() },
                onOpenCompaction = { id -> navController.navigate("compaction/$id") }
            )
        }

        // 服务商管理（T2）
        composable(route = "providers") {
            ProvidersScreen(onBack = { navController.popBackStack() })
        }

        // 人格管理（T5）
        composable(route = "personas") {
            PersonasScreen(onBack = { navController.popBackStack() })
        }

        // 提示词模板（T5）
        composable(route = "prompts") {
            PromptsScreen(onBack = { navController.popBackStack() })
        }

        // 设置（T5）
        composable(route = "settings") {
            SettingsScreen(onBack = { navController.popBackStack() })
        }

        // 压缩时间线（T4）
        composable(
            route = "compaction/{conversationId}",
            arguments = listOf(navArgument("conversationId") { type = NavType.LongType })
        ) { backStackEntry ->
            val conversationId = backStackEntry.arguments?.getLong("conversationId") ?: 0L
            CompactionTimelineScreen(
                conversationId = conversationId,
                onBack = { navController.popBackStack() },
                onOpenBatch = { batchId -> navController.navigate("compactionBatch/$conversationId/$batchId") }
            )
        }

        // 压缩批次详情（T4）
        composable(
            route = "compactionBatch/{conversationId}/{batchId}",
            arguments = listOf(
                navArgument("conversationId") { type = NavType.LongType },
                navArgument("batchId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val conversationId = backStackEntry.arguments?.getLong("conversationId") ?: 0L
            val batchId = backStackEntry.arguments?.getLong("batchId") ?: 0L
            CompactionBatchScreen(
                conversationId = conversationId,
                batchId = batchId,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
