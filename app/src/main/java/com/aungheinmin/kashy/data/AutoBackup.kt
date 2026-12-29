package com.aungheinmin.kashy.data

import kotlinx.coroutines.flow.StateFlow
import java.io.IOException

enum class AutoBackupInterval(val days: Int) { OFF(0), DAILY(1), EVERY_3_DAYS(3), WEEKLY(7) }

sealed interface DriveToken {
    data class Granted(val token: String) : DriveToken

    /** Google wants the person to agree again, which a background backup can't show. */
    data object NeedsPerson : DriveToken

    data object Failed : DriveToken
}

/**
 * One automatic backup, the same as Back up now. Anything that needs the person, such as
 * agreeing to Drive access again, pauses automatic backups until a backup from Settings goes through.
 */
class AutoBackup(
    private val backups: DriveBackups,
    private val account: StateFlow<AccountState>,
    private val token: suspend (email: String) -> DriveToken,
    private val files: (String) -> DriveClient = ::HttpDrive,
) {
    enum class Result { DONE, RETRY, PAUSED, SKIPPED }

    suspend fun run(): Result {
        val email = account.value.driveEmail ?: return Result.SKIPPED
        val t = when (val got = token(email)) {
            is DriveToken.Granted -> got.token
            DriveToken.NeedsPerson -> return pause(email)
            DriveToken.Failed -> return Result.RETRY
        }
        if (account.value.driveEmail != email) return Result.SKIPPED
        return try {
            backups.backUp(files(t))
            Result.DONE
        } catch (e: DriveException) {
            if (e.status == 401 || e.status == 403) pause(email) else Result.RETRY
        } catch (e: IOException) {
            Result.RETRY
        } catch (e: SyncFormatException) {
            pause(email)
        }
    }

    private fun pause(email: String): Result {
        if (account.value.driveEmail != email) return Result.SKIPPED
        backups.pauseAuto()
        return Result.PAUSED
    }
}
