package com.argama147.todaytodo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.feature.tasks.TasksRoute
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TodoTheme {
                // 画面が増えたら、ここで Navigation 3 の切り替えにする
                TasksRoute()
            }
        }
    }
}
