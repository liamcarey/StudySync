
package com.example.studysync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Study group data model
// Shared UI/network model. Nullable ID and coordinates distinguish unsaved or unavailable values; joined is relative to the authenticated user.
data class StudyGroup(
    val course: String,
    val title: String,
    val location: String,
    val time: String,
    val members: Int,
    val joined: Boolean = false,
    val id: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distanceKm: Double? = null
)

// =====================================
// HOME SCREEN
// =====================================

@Composable
// Render the group collection and forward user actions to the root composable. This screen does not directly write to PostgreSQL.
fun HomeScreen(
    studyGroups: List<StudyGroup>,
    onCreateClick: () -> Unit,
    onMapClick: () -> Unit,
    onJoinGroup: (Int) -> Unit,
    onLeaveGroup: (Int) -> Unit,
    onOpenChat: (StudyGroup) -> Unit,
    onProfileClick: () -> Unit
) {

    Scaffold(

        topBar = {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 20.dp,
                        end = 16.dp,
                        top = 36.dp,
                        bottom = 12.dp
                    ),

                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    text = "StudySync",
                    style = MaterialTheme.typography.headlineMedium
                )

                // Delegate navigation to the root; logout now lives only on ProfileScreen.
                TextButton(
                    onClick = onProfileClick
                ) {
                    Text(
                        text = "Profile",
                        color = Color(0xFF6849A5)
                    )
                }
            }
        },

        floatingActionButton = {

            FloatingActionButton(
                onClick = onCreateClick,
                containerColor = Color(0xFF6849A5),
                contentColor = Color.White
            ) {
                Text("+")
            }
        }

    ) { paddingValues ->

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),

            verticalArrangement = Arrangement.spacedBy(12.dp),

            contentPadding = PaddingValues(bottom = 88.dp)
        ) {

            // Google Maps navigation
            item {

                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 12.dp)
                ) {

                    Button(
                        onClick = onMapClick,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF6849A5)
                        )
                    ) {
                        Text("View Study Groups on Map")
                    }

                    Text(
                        text = "Available Study Groups",
                        style = MaterialTheme.typography.titleLarge
                    )
                }
            }

            // Study group list
            itemsIndexed(
                items = studyGroups,
                key = { index, group ->
                    group.id?.toString() ?: "local-$index"
                }
            ) { index, group ->

                StudyGroupCard(
                    group = group,

                    onJoinClick = {
                        onJoinGroup(index)
                    },

                    onLeaveClick = {
                        onLeaveGroup(index)
                    },

                    onChatClick = {
                        onOpenChat(group)
                    }
                )
            }
        }
    }
}

// =====================================
// INDIVIDUAL STUDY GROUP CARD
// =====================================

@Composable
// Each card presents one group; membership controls and chat navigation depend on the server-derived joined flag.
fun StudyGroupCard(
    group: StudyGroup,
    onJoinClick: () -> Unit,
    onLeaveClick: () -> Unit,
    onChatClick: () -> Unit
) {

    // Key dialog state by group ID to avoid reusing a confirmation state for a different group.
    var showJoinDialog by remember(group.id) {
        mutableStateOf(false)
    }

    var showLeaveDialog by remember(group.id) {
        mutableStateOf(false)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {

                // Existing members can enter chat; nonmembers must join before accessing it. Backend authorization remains essential.
                if (group.joined) {

                    // Members can access the chat
                    onChatClick()

                } else {

                    // Non-members must join first
                    showJoinDialog = true
                }
            }
    ) {

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            Text(
                text = group.course,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            Text(
                text = group.title,
                style = MaterialTheme.typography.titleMedium
            )

            Text(
                text = "Location: ${group.location}"
            )

            Text(
                text = "Time: ${group.time}"
            )

            Text(
                text = "Members: ${group.members}"
            )

            // Display distance when available
            group.distanceKm?.let { distance ->

                Text(
                    text = "Distance: $distance km",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (group.joined) {

                // Student is already a member

                Text(
                    text = "Tap card to open group chat",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Button(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.weight(1f),

                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = Color(0xFFD1E7D5),
                            disabledContentColor = Color(0xFF166534)
                        )
                    ) {
                        Text("Joined")
                    }

                    OutlinedButton(
                        onClick = {
                            showLeaveDialog = true
                        },

                        modifier = Modifier.weight(1f),

                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text("Leave Group")
                    }
                }

            } else {

                // Student is not a member

                Button(
                    onClick = onJoinClick,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Join Group")
                }
            }
        }
    }

    // =====================================
    // JOIN GROUP CONFIRMATION
    // =====================================

    if (showJoinDialog) {

        AlertDialog(

            onDismissRequest = {
                showJoinDialog = false
            },

            title = {
                Text("Join Study Group")
            },

            text = {
                Text(
                    "You must join ${group.title} before accessing its group chat."
                )
            },

            confirmButton = {

                TextButton(
                    onClick = {
                        showJoinDialog = false
                        onJoinClick()
                    }
                ) {
                    Text("Join Group")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        showJoinDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // =====================================
    // LEAVE GROUP CONFIRMATION
    // =====================================

    if (showLeaveDialog) {

        AlertDialog(

            onDismissRequest = {
                showLeaveDialog = false
            },

            title = {
                Text("Leave Study Group?")
            },

            text = {
                Text(
                    "Are you sure you want to leave ${group.title}? " +
                            "You will need to join again to access its group chat."
                )
            },

            confirmButton = {

                TextButton(
                    onClick = {
                        showLeaveDialog = false
                        onLeaveClick()
                    }
                ) {
                    Text(
                        text = "Leave Group",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        showLeaveDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
