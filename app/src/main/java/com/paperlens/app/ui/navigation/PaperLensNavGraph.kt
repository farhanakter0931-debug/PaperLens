package com.paperlens.app.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.paperlens.app.AppContainer
import com.paperlens.app.ui.screens.LibraryScreen
import com.paperlens.app.ui.screens.ReaderScreen
import com.paperlens.app.ui.screens.SettingsScreen
import com.paperlens.app.ui.viewmodel.LibraryViewModel
import com.paperlens.app.ui.viewmodel.ReaderViewModel
import com.paperlens.app.ui.viewmodel.SettingsViewModel

private object Routes {
    const val LIBRARY = "library"
    const val READER = "reader/{paperId}"
    const val SETTINGS = "settings"

    fun reader(paperId: String) = "reader/$paperId"
}

@Composable
fun PaperLensNavGraph(
    container: AppContainer,
    incomingPdfUri: Uri?,
    onIncomingPdfHandled: () -> Unit
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = Routes.LIBRARY
    ) {
        composable(Routes.LIBRARY) {
            val libraryVm: LibraryViewModel = viewModel(
                factory = LibraryViewModel.Factory(
                    paperStore = container.paperStore,
                    settingsRepository = container.settingsRepository
                )
            )

            LaunchedEffect(incomingPdfUri) {
                if (incomingPdfUri != null) {
                    libraryVm.importPdf(incomingPdfUri) { paperId ->
                        onIncomingPdfHandled()
                        navController.navigate(Routes.reader(paperId))
                    }
                }
            }

            LibraryScreen(
                viewModel = libraryVm,
                isFirebaseConfigured = container.aiService.isFirebaseConfigured,
                onOpenPaper = { paperId ->
                    navController.navigate(Routes.reader(paperId))
                },
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS)
                }
            )
        }

        composable(
            route = Routes.READER,
            arguments = listOf(navArgument("paperId") { type = NavType.StringType })
        ) { backStackEntry ->
            val paperId = backStackEntry.arguments?.getString("paperId").orEmpty()
            val readerVm: ReaderViewModel = viewModel(
                key = "reader_$paperId",
                factory = ReaderViewModel.Factory(
                    paperId = paperId,
                    paperStore = container.paperStore,
                    aiService = container.aiService,
                    settingsRepository = container.settingsRepository
                )
            )
            ReaderScreen(
                viewModel = readerVm,
                onBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(Routes.SETTINGS) {
            val settingsVm: SettingsViewModel = viewModel(
                factory = SettingsViewModel.Factory(
                    settingsRepository = container.settingsRepository,
                    aiService = container.aiService,
                    paperStore = container.paperStore
                )
            )
            SettingsScreen(
                viewModel = settingsVm,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
