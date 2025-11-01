package com.example.twinmind

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.example.twinmind.ui.theme.TwinMindTheme
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.composable
import com.example.twinmind.ui.screens.DashboardScreen
import com.example.twinmind.ui.screens.RecordScreen
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TwinMindTheme {
                val nav = rememberNavController()
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    NavHost(navController = nav, startDestination = "dashboard", modifier = Modifier.padding(innerPadding)) {
                        composable("dashboard") {
                            DashboardScreen(
                                onOpenSession = { nav.navigate("session/${it}") },
                                onOpenRecording = { nav.navigate("record") }
                            )
                        }
                        composable("record") {
                            RecordScreen(
                                onNavigateBack = { nav.popBackStack() }
                            )
                        }
                        composable("session/{id}") { backStackEntry ->
                            val sessionId = backStackEntry.arguments?.getString("id")?.toLongOrNull() ?: -1L
                            RecordScreen(
                                sessionId = sessionId,
                                onNavigateBack = { nav.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun AppPreview() {
    TwinMindTheme {
        Text("TwinMind")
    }
}
