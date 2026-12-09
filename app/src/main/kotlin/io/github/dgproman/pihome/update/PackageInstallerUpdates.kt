package io.github.dgproman.pihome.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import io.github.dgproman.pihome.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Installs through [PackageInstaller]: the file is written straight into an
 * install session, so it is never kept anywhere another app could swap it.
 *
 * The first time, Android asks the person to let this app install apps; every
 * time, it asks whether to update. Both are Android's own screens, started by
 * [UpdateReceiver] when Android says it needs the person.
 */
class PackageInstallerUpdates(
    private val context: Context,
) : AppInstaller {
    override suspend fun install(
        size: Long,
        write: suspend (OutputStream) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params =
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(size)
            }
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            session.openWrite(APK_NAME, 0, size).use { out ->
                write(out)
                session.fsync(out)
            }
            val status = Intent(context, UpdateReceiver::class.java).setPackage(context.packageName)
            // Mutable, because Android fills in the outcome.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            session.close()
        } catch (e: Throwable) {
            session.abandon()
            throw e
        }
    }

    private companion object {
        const val APK_NAME = "pihome.apk"
    }
}

/** What Android says of an install session: it needs the person, or how it ended. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.confirmation() ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }

            // Success ends this process; a person who said no needs telling nothing.
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}

            else -> {
                Log.w(TAG, "the update was not installed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Toast.makeText(context, R.string.update_not_installed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun Intent.confirmation(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(Intent.EXTRA_INTENT)
        }

    private companion object {
        const val TAG = "AppUpdates"
    }
}
