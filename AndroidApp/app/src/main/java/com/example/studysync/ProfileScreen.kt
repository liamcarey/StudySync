package com.example.studysync

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Read-only account screen. AuthUser is the typed model parsed from the login
 * response by StudySyncApi. The parent owns authentication and navigation;
 * this composable receives immutable account data and event callbacks.
 * No password, JWT, database connection or network operation belongs here.
 */
@Composable
fun ProfileScreen(user: AuthUser, onBack: () -> Unit, onLogout: () -> Unit) {
    // Handle the Android system back gesture just like the visible Back button.
    // BackHandler is active only while this composable is in the composition.
    BackHandler(onBack = onBack)

    // Scaffold supplies content insets; the content column applies them so
    // the profile does not overlap the system bars.
    Scaffold { paddingValues ->
        Column(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TextButton(onClick = onBack, modifier = Modifier.align(Alignment.Start)) {
                Text("← Back")
            }
            Spacer(Modifier.height(24.dp))
            Text("My Profile", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(32.dp))

            // String interpolation combines the two server-returned name fields.
            // Compose renders the supplied model again when the parent changes it;
            // there is no duplicated editable name or email state in this screen.
            Text("Full name", style = MaterialTheme.typography.labelLarge)
            Text("${user.firstName} ${user.lastName}".trim(),
                style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(24.dp))
            Text("Email address", style = MaterialTheme.typography.labelLarge)
            Text(user.email, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(40.dp))

            // The callback clears the session in MainActivity. Keeping that logic
            // outside the UI avoids multiple competing sources of session truth.
            // Logging out is not the same as leaving a study group or deleting an account.
            Button(
                onClick = onLogout,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6849A5))
            ) { Text("Log Out") }
        }
    }
}
