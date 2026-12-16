// Engineered by uncoalesced
package com.uncoalesced.stickykeys.capture

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ScreenshotHelper {
    /**
     * The newest image whose name says it is a screenshot, or failing that the newest image.
     *
     * Filtered and limited in the query rather than by walking the cursor: a gallery of
     * thousands of photos with no screenshot used to be read row by row, on the main thread.
     */
    suspend fun getLastScreenshotUri(context: Context): Uri? =
        withContext(Dispatchers.IO) {
            val byName = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
            newestImage(context, byName, arrayOf("%screenshot%"))
                ?: newestImage(context, null, null)
        }

    private fun newestImage(
        context: Context,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Uri? {
        val args =
            Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                putStringArray(
                    ContentResolver.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.Images.Media.DATE_ADDED),
                )
                putInt(
                    ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    ContentResolver.QUERY_SORT_DIRECTION_DESCENDING,
                )
                putInt(ContentResolver.QUERY_ARG_LIMIT, 1)
            }
        return context.contentResolver
            .query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                args,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    cursor.getLong(0),
                )
            }
    }
}
