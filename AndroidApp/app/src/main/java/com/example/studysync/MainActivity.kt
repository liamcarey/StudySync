
package com.example.studysync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.tasks.await

// Navigation is represented by an enum rather than separate Android activities. Changing currentScreen selects a different composable in the when expression.
enum class AppScreen {
    LANDING,
    SIGNUP,
    LOGIN,
    HOME,
    MAP,
    CHAT,
    PROFILE
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                StudySyncApp()
            }
        }
    }
}

@Composable
// The root composable owns session and navigation state. Child screens receive callbacks, separating rendering from network operations.
fun StudySyncApp() {

    var currentScreen by remember {
        mutableStateOf(AppScreen.LANDING)
    }

    val scope = rememberCoroutineScope()


    // =====================================
    // GPS LOCATION MANAGEMENT
    // =====================================

    val context = LocalContext.current

    // Google Play Services combines available location signals; remember avoids recreating the client on every recomposition.
    val fusedLocationClient = remember {
        LocationServices.getFusedLocationProviderClient(context)
    }

    var locationPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var userLatitude by remember {
        mutableStateOf<Double?>(null)
    }

    var userLongitude by remember {
        mutableStateOf<Double?>(null)
    }

    var locationError by remember {
        mutableStateOf<String?>(null)
    }

    val locationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->

            locationPermissionGranted =
                permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                        permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        }


    // =====================================
    // RETRIEVE CURRENT GPS LOCATION
    // =====================================

    // Location acquisition runs when map navigation or permission state changes; a missing fix must not be treated as a real coordinate.
    LaunchedEffect(currentScreen, locationPermissionGranted) {

        if (currentScreen == AppScreen.MAP) {

            if (!locationPermissionGranted) {

                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )

            } else {

                try {

                    locationError = null

                    val location = try {
                        fusedLocationClient.getCurrentLocation(
                            Priority.PRIORITY_HIGH_ACCURACY,
                            com.google.android.gms.tasks.CancellationTokenSource().token
                        ).await()
                    } catch (e: Exception) {
                        null
                    } ?: fusedLocationClient.lastLocation.await()

                    if (location != null) {

                        userLatitude = location.latitude
                        userLongitude = location.longitude

                    } else {

                        locationError = "Unable to determine your location. Please enable GPS."

                    }

                } catch (e: SecurityException) {

                    locationError = "Location permission is required."

                } catch (e: Exception) {

                    locationError = e.message ?: "Failed to retrieve GPS location."

                }
            }
        }
    }


    // Authentication state
    var authLoading by remember {
        mutableStateOf(false)
    }

    var authError by remember {
        mutableStateOf<String?>(null)
    }

    var authMessage by remember {
        mutableStateOf<String?>(null)
    }

// Store JWT returned by backend
    // The JWT is held in Compose memory for authenticated requests; this is not durable session storage.
    var authToken by remember {
        mutableStateOf<String?>(null)
    }

    // Keep the authenticated identity alongside the JWT in root Compose state.
    // The login response already contains this typed AuthUser, so the profile
    // needs neither another HTTP request nor a new database table. remember
    // retains the value across recompositions, not process death or recreation.
    var authenticatedUser by remember { mutableStateOf<AuthUser?>(null) }

    var selectedChatGroup by remember { mutableStateOf<StudyGroup?>(null) }
    var membershipLoading by remember { mutableStateOf(false) }
    // Observable list mutations trigger UI updates without manually rebuilding views.
    val studyGroups = remember {
        mutableStateListOf<StudyGroup>()
    }

    var showCreateGroup by remember {
        mutableStateOf(false)
    }

    var isLoading by remember {
        mutableStateOf(false)
    }

    var loadError by remember {
        mutableStateOf<String?>(null)
    }

    var refreshVersion by remember {
        mutableIntStateOf(0)
    }

    // Retrieve study groups from PostgreSQL

    // Reload the authoritative server list when returning home or invalidating the refresh counter. Network work runs off the UI thread.
    LaunchedEffect(currentScreen, refreshVersion, authToken) {

        if (currentScreen == AppScreen.HOME) {

            val token = authToken

            if (token == null) {
                loadError = "Authentication token is missing"
                return@LaunchedEffect
            }

            isLoading = true
            loadError = null

            try {

                val groups = withContext(Dispatchers.IO) {
                    StudySyncApi.getGroups(token)
                }

                studyGroups.clear()
                studyGroups.addAll(groups)

            } catch (e: Exception) {

                loadError = e.message ?: "Failed to load study groups"

            } finally {

                isLoading = false
            }
        }
    }


    when (currentScreen) {

        // LANDING SCREEN
        AppScreen.LANDING -> {

            LandingScreen(
                onSignUp = {
                    currentScreen = AppScreen.SIGNUP
                },

                onLogin = {
                    currentScreen = AppScreen.LOGIN
                }
            )
        }

        // SIGNUP SCREEN
        AppScreen.SIGNUP -> {

            SignUpScreen(

                // Delegate registration to the API on an IO dispatcher; the server is responsible for persistent account creation.
                onSignUp = { first, last, email, password ->

                    scope.launch {

                        authLoading = true
                        authError = null
                        authMessage = null

                        try {

                            withContext(Dispatchers.IO) {

                                StudySyncApi.signUp(
                                    first,
                                    last,
                                    email,
                                    password
                                )
                            }

                            currentScreen = AppScreen.LOGIN

                            authMessage =
                                "Account created successfully! Please log in."

                        } catch (e: Exception) {

                            authError =
                                e.message ?: "Registration failed"

                        } finally {

                            authLoading = false
                        }
                    }
                },

                onLoginClick = {
                    currentScreen = AppScreen.LOGIN
                },

                onBack = {
                    currentScreen = AppScreen.LANDING
                }
            )
        }

        // LOGIN SCREEN
        // LOGIN SCREEN
        AppScreen.LOGIN -> {

            LoginScreen(

                // Authenticate against the server, retain the returned token and transition to the home screen only on success.
                onLogin = { email, password ->

                    scope.launch {

                        authLoading = true
                        authError = null
                        authMessage = null

                        try {

                            // Send login request to backend
                            val result = withContext(Dispatchers.IO) {

                                StudySyncApi.login(
                                    email,
                                    password
                                )
                            }

                            // Store JWT token in application state
                            authToken = result.token
                            // Use the server-returned identity, not the editable login form.
                            // Both values are assigned before navigation to authenticated screens.
                            authenticatedUser = result.user

                            // Login successful
                            currentScreen = AppScreen.HOME

                        } catch (e: Exception) {

                            // Display authentication error
                            authError =
                                e.message ?: "Login failed"

                        } finally {

                            authLoading = false
                        }
                    }
                },

                onSignUpClick = {
                    currentScreen = AppScreen.SIGNUP
                },

                onBack = {
                    currentScreen = AppScreen.LANDING
                }
            )
        }

        // HOME SCREEN
        AppScreen.HOME -> {

            if (showCreateGroup) {

                CreateGroupScreen(

                    // Send the form model to the backend; use the returned persisted group rather than inventing a local database ID.
                    onCreateGroup = { newGroup ->

                        val token = authToken

                        if (token == null) {
                            loadError = "Authentication token is missing"
                        } else {

                            scope.launch {

                                try {

                                    val savedGroup = withContext(Dispatchers.IO) {
                                        StudySyncApi.createGroup(newGroup, token)
                                    }

                                    studyGroups.add(0, savedGroup)

                                    showCreateGroup = false
                                    loadError = null

                                } catch (e: Exception) {

                                    loadError = e.message
                                        ?: "Failed to create study group"
                                }
                            }
                        }
                    },


                    onBack = {
                        showCreateGroup = false
                    }
                )

            } else if (isLoading) {

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }

            } else if (loadError != null) {

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),

                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {

                    Text(
                        text = "Failed to load groups: $loadError"
                    )

                    Spacer(
                        modifier = Modifier.height(16.dp)
                    )

                    Button(
                        onClick = {
                            refreshVersion++
                        }
                    ) {
                        Text("Retry")
                    }
                }

            } else {

                HomeScreen(
                    studyGroups = studyGroups,

                    onCreateClick = {
                        showCreateGroup = true
                    },

                    // NEW: Open Google Maps
                    onMapClick = {
                        currentScreen = AppScreen.MAP
                    },


                    // Resolve the selected group, submit membership to the server, then copy the returned count and joined flag into observable state.
                    onJoinGroup = { index ->
                        val group = studyGroups.getOrNull(index)
                        val token = authToken
                        val id = group?.id
                        if (group != null && id != null && token != null && !membershipLoading) {
                            membershipLoading = true
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) { StudySyncApi.joinGroup(id, token) }
                                    val updated = group.copy(joined = result.joined, members = result.members)
                                    val i = studyGroups.indexOfFirst { it.id == id }
                                    if (i >= 0) studyGroups[i] = updated
                                    if (updated.joined) { selectedChatGroup = updated; currentScreen = AppScreen.CHAT }
                                } catch(e: Exception) { authError = e.message } finally { membershipLoading = false }
                            }
                        }
                    },
                    // The server removes membership and returns the authoritative count; leaving is distinct from navigating back from chat.
                    onLeaveGroup = { index ->
                        val group = studyGroups.getOrNull(index)
                        val id = group?.id
                        val token = authToken
                        if (id != null && token != null && !membershipLoading) {
                            membershipLoading = true
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) { StudySyncApi.leaveGroup(id,token) }
                                    val i = studyGroups.indexOfFirst { it.id == id }
                                    if(i >= 0) studyGroups[i] = studyGroups[i].copy(joined=result.joined,members=result.members)
                                } catch(e: Exception) { authError=e.message } finally { membershipLoading=false }
                            }
                        }
                    },
                    // Keep the selected group in root state so the chat receives its ID and the current session token.
                    onOpenChat = { group ->
                        if(group.joined && !membershipLoading) { selectedChatGroup=group; currentScreen=AppScreen.CHAT }
                    },
                    // Navigation is a callback: HomeScreen does not own session state.
                    onProfileClick = { currentScreen = AppScreen.PROFILE }

                )
            }
        }

        // PROFILE SCREEN: only render when both identity and token are present.
        AppScreen.PROFILE -> {
            val user = authenticatedUser
            if (user != null && authToken != null) {
                ProfileScreen(
                    user = user,
                    onBack = { currentScreen = AppScreen.HOME },
                    onLogout = {
                        // Clear all account-specific state before returning to landing.
                        // This prevents a subsequent login from displaying the previous user's data.
                        // Local logout does not revoke a JWT on the server or delete memberships.
                        authToken = null
                        authenticatedUser = null
                        selectedChatGroup = null
                        studyGroups.clear()
                        showCreateGroup = false
                        loadError = null
                        authError = null
                        authMessage = null
                        userLatitude = null
                        userLongitude = null
                        locationError = null
                        currentScreen = AppScreen.LANDING
                    }
                )
            } else {
                // Navigation is a side effect; do not mutate state during composition.
                LaunchedEffect(Unit) { currentScreen = AppScreen.LANDING }
            }
        }

        // CHAT SCREEN
        AppScreen.CHAT -> {
            val group = selectedChatGroup
            val token = authToken
            if(group != null && token != null && group.joined) {
                ChatScreen(group,token) { selectedChatGroup=null; currentScreen=AppScreen.HOME }
            } else { LaunchedEffect(Unit) { currentScreen=AppScreen.HOME } }
        }
        AppScreen.MAP -> {

            val token = authToken

            if (token != null) {


                StudyMapScreen(
                    studyGroups = studyGroups,

                    token = token,

                    userLatitude = userLatitude,
                    userLongitude = userLongitude,

                    onBack = {
                        currentScreen = AppScreen.HOME
                    }
                )


            } else {

                Text("Please log in to view study groups.")

            }
        }
    }


// AUTHENTICATION LOADING DIALOG
    if (authLoading || membershipLoading) {

        AlertDialog(
            onDismissRequest = {},

            title = {
                Text("Please wait")
            },

            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    CircularProgressIndicator()

                    Spacer(
                        modifier = Modifier.width(16.dp)
                    )

                    Text("Connecting to server...")
                }
            },

            confirmButton = {}
        )
    }


// AUTHENTICATION ERROR DIALOG
    if (authError != null) {

        AlertDialog(
            onDismissRequest = {
                authError = null
            },

            title = {
                Text("Authentication Error")
            },

            text = {
                Text(authError ?: "")
            },

            confirmButton = {

                TextButton(
                    onClick = {
                        authError = null
                    }
                ) {
                    Text("OK")
                }
            }
        )
    }


// REGISTRATION SUCCESS DIALOG
    if (authMessage != null) {

        AlertDialog(
            onDismissRequest = {
                authMessage = null
            },

            title = {
                Text("Registration Successful")
            },

            text = {
                Text(authMessage ?: "")
            },

            confirmButton = {

                TextButton(
                    onClick = {
                        authMessage = null
                    }
                ) {
                    Text("Continue")
                }
            }
        )
    }

}
