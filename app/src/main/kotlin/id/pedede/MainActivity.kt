package id.pedede

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import id.pedede.ui.CreateProjectScreen
import id.pedede.ui.MediaAccess
import id.pedede.ui.OnboardingScreen
import id.pedede.ui.ProjectsScreen
import id.pedede.ui.TimelineScreen
import id.pedede.ui.theme.PedeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as PedeApp).container
        setContent { PedeTheme { PedeNavHost(container) } }
    }
}

@Composable
fun PedeNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val start = if (container.mediaAccess() == MediaAccess.NONE) "onboarding" else "projects"
    NavHost(nav, startDestination = start) {
        composable("onboarding") {
            OnboardingScreen(onGranted = { nav.navigate("projects") { popUpTo("onboarding") { inclusive = true } } })
        }
        composable("projects") {
            ProjectsScreen(container, onCreate = { nav.navigate("create") }, onOpen = { nav.navigate("timeline/$it") })
        }
        composable("create") {
            CreateProjectScreen(container, onBack = { nav.popBackStack() },
                onStarted = { id -> nav.navigate("timeline/$id") { popUpTo("projects") } })
        }
        composable("timeline/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            TimelineScreen(container, entry.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
        }
    }
}
