package com.example.twinmind.ui.navigation

object NavRoutes {
    const val Dashboard = "dashboard"
    const val Session = "session"
    const val QuestionDetail = "question/{id}"

    fun questionDetail(id: String) = "question/$id"
}


