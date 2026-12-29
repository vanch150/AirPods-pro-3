/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.presentation.components.common

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import me.kavishdevar.librepods.BuildConfig
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItemOrientation
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem

private const val RELEASES = "https://github.com/vanch150/AirPods-pro-3/releases"

@Composable
fun AppInfoCard() {
    val context = LocalContext.current
    val errorOpeningGitHubLink = stringResource(R.string.error_opening_github_link)
    StyledList(title = stringResource(R.string.about)) {
        styledListItem(
            contentText = stringResource(R.string.about_project_title),
            supportingText = stringResource(R.string.about_project_credits),
            orientation = StyledListItemOrientation.Vertical,
            enabled = false
        )

        styledListItem(
            contentText = stringResource(R.string.version),
            supportingText = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, RELEASES.toUri()))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, errorOpeningGitHubLink, Toast.LENGTH_SHORT).show()
                }
            }
        )

        styledListItem(
            contentText = stringResource(R.string.package_id_label),
            supportingText = BuildConfig.APPLICATION_ID,
            enabled = false
        )

        styledListItem(
            contentText = stringResource(R.string.build_type),
            supportingText = "${BuildConfig.ARCH_LABEL} · ${BuildConfig.BUILD_TYPE}",
            enabled = false
        )
    }
}
