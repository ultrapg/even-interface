package com.eveninterface.connect.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import com.eveninterface.protocol.AppMetadataModel
import com.eveninterface.protocol.AuthorizationStateModel
import com.eveninterface.protocol.AuthorizationStatus
import com.eveninterface.protocol.PermissionScope
import com.eveninterface.protocol.ProtocolError
import com.eveninterface.protocol.ProtocolErrorCode
import java.security.MessageDigest

data class VerifiedCallerIdentity(
    val uid: Int,
    val packageName: String,
    val signingCertSha256: String,
)

fun interface CallerIdentityVerifier {
    fun verifyCaller(claimedPackageName: String): Result<VerifiedCallerIdentity>
}

/**
 * Verifies Android Binder IPC callers via `Binder.getCallingUid()`, `PackageManager.getPackagesForUid`,
 * and APK signing certificate SHA-256 digests so third-party apps cannot spoof package names or
 * preserve authorizations across re-signing.
 */
class AndroidCallerIdentityVerifier(private val context: Context) : CallerIdentityVerifier {
    override fun verifyCaller(claimedPackageName: String): Result<VerifiedCallerIdentity> {
        val uid = Binder.getCallingUid()
        val pm = context.packageManager
        val packages = pm.getPackagesForUid(uid)
        if (packages == null || !packages.contains(claimedPackageName)) {
            return Result.failure(
                SecurityException("Caller UID $uid does not own package '$claimedPackageName'"),
            )
        }
        val certDigest = readSigningCertSha256(pm, claimedPackageName)
            ?: return Result.failure(SecurityException("Unable to inspect signing certificate for $claimedPackageName"))
        return Result.success(
            VerifiedCallerIdentity(
                uid = uid,
                packageName = claimedPackageName,
                signingCertSha256 = certDigest,
            ),
        )
    }

    private fun readSigningCertSha256(pm: PackageManager, packageName: String): String? {
        return runCatching {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return null
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val first = signatures?.firstOrNull() ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }
}

/**
 * Enforces explicit user authorization, granular permissions, and signing-certificate pinning
 * for all third-party Android clients communicating with Interface Connect.
 */
class AuthorizationManager(
    private val repository: AppRegistryRepository,
    private val identityVerifier: CallerIdentityVerifier,
    private val onAuthorizationChanged: (String, AuthorizationStateModel) -> Unit = { _, _ -> },
    private val onAppsUpdated: () -> Unit = {},
) {
    fun verifyCaller(claimedPackageName: String): Result<VerifiedCallerIdentity> =
        identityVerifier.verifyCaller(claimedPackageName)

    fun registerApp(metadata: AppMetadataModel): Result<AuthorizationStateModel> {
        val caller = identityVerifier.verifyCaller(metadata.packageName).getOrElse {
            return Result.failure(it)
        }
        val existing = repository.get(caller.packageName)
        val now = System.currentTimeMillis()
        val nextRecord = if (existing == null) {
            RegisteredAppRecord(
                packageName = caller.packageName,
                displayName = metadata.displayName.take(40).ifBlank { caller.packageName },
                sdkVersion = metadata.sdkVersion,
                appVersion = metadata.appVersion,
                signingCertSha256 = caller.signingCertSha256,
                status = AuthorizationStatus.PENDING,
                grantedPermissions = emptySet(),
                pendingPermissions = emptySet(),
                registeredAtMs = now,
                lastSeenAtMs = now,
            )
        } else if (existing.signingCertSha256 != caller.signingCertSha256) {
            // Signing certificate changed -> revoke immediately and require fresh user approval
            existing.copy(
                displayName = metadata.displayName.take(40).ifBlank { existing.displayName },
                sdkVersion = metadata.sdkVersion,
                appVersion = metadata.appVersion,
                signingCertSha256 = caller.signingCertSha256,
                status = AuthorizationStatus.PENDING,
                grantedPermissions = emptySet(),
                pendingPermissions = emptySet(),
                lastSeenAtMs = now,
            )
        } else {
            existing.copy(
                displayName = metadata.displayName.take(40).ifBlank { existing.displayName },
                sdkVersion = metadata.sdkVersion,
                appVersion = metadata.appVersion,
                lastSeenAtMs = now,
            )
        }

        repository.upsert(nextRecord)
        val state = nextRecord.toAuthState()
        onAuthorizationChanged(caller.packageName, state)
        onAppsUpdated()
        return Result.success(state)
    }

    fun requestPermissions(
        claimedPackageName: String,
        requested: Set<PermissionScope>,
    ): Result<AuthorizationStateModel> {
        val caller = identityVerifier.verifyCaller(claimedPackageName).getOrElse {
            return Result.failure(it)
        }
        val existing = repository.get(caller.packageName)
            ?: return Result.failure(IllegalStateException("Application ${caller.packageName} is not registered"))
        if (existing.signingCertSha256 != caller.signingCertSha256) {
            revokeApp(caller.packageName)
            return Result.failure(SecurityException("Signing certificate changed; authorization revoked"))
        }

        val ungranted = requested - existing.grantedPermissions
        val updated = repository.update(caller.packageName) { rec ->
            rec.copy(
                pendingPermissions = (rec.pendingPermissions + ungranted),
                lastSeenAtMs = System.currentTimeMillis(),
            )
        } ?: existing

        val state = updated.toAuthState()
        onAuthorizationChanged(caller.packageName, state)
        return Result.success(state)
    }

    fun getAuthorizationState(claimedPackageName: String): Result<AuthorizationStateModel> {
        val caller = identityVerifier.verifyCaller(claimedPackageName).getOrElse {
            return Result.failure(it)
        }
        val existing = repository.get(caller.packageName)
            ?: return Result.success(
                AuthorizationStateModel(
                    packageName = caller.packageName,
                    status = AuthorizationStatus.PENDING,
                ),
            )
        if (existing.signingCertSha256 != caller.signingCertSha256) {
            revokeApp(caller.packageName)
            return Result.success(
                AuthorizationStateModel(
                    packageName = caller.packageName,
                    status = AuthorizationStatus.REVOKED,
                ),
            )
        }
        return Result.success(existing.toAuthState())
    }

    fun checkSessionOpeningAllowed(claimedPackageName: String): ProtocolError? {
        val caller = identityVerifier.verifyCaller(claimedPackageName).getOrElse {
            return ProtocolError(ProtocolErrorCode.AUTH_FAILED, it.message ?: "Caller verification failed")
        }
        val record = repository.get(caller.packageName)
            ?: return ProtocolError(ProtocolErrorCode.NOT_AUTHORIZED, "App is not registered")
        if (record.signingCertSha256 != caller.signingCertSha256) {
            revokeApp(caller.packageName)
            return ProtocolError(ProtocolErrorCode.NOT_AUTHORIZED, "App signing certificate changed; re-approval required")
        }
        return when (record.status) {
            AuthorizationStatus.AUTHORIZED -> null
            AuthorizationStatus.PENDING -> ProtocolError(
                ProtocolErrorCode.NOT_AUTHORIZED,
                "App '${record.displayName}' is awaiting user approval in Interface Connect",
            )
            AuthorizationStatus.DENIED,
            AuthorizationStatus.REVOKED,
            -> ProtocolError(
                ProtocolErrorCode.NOT_AUTHORIZED,
                "App '${record.displayName}' is ${record.status.name.lowercase()} by user",
            )
        }
    }

    fun hasPermission(packageName: String, scope: PermissionScope): Boolean {
        val record = repository.get(packageName) ?: return false
        return record.status == AuthorizationStatus.AUTHORIZED && record.grantedPermissions.contains(scope)
    }

    // ---- Explicit user actions from Interface Connect UI ----

    fun approveApp(packageName: String, grantPendingPermissions: Boolean = true) {
        val updated = repository.update(packageName) { rec ->
            val granted = if (grantPendingPermissions) {
                rec.grantedPermissions + rec.pendingPermissions
            } else {
                rec.grantedPermissions
            }
            rec.copy(
                status = AuthorizationStatus.AUTHORIZED,
                grantedPermissions = granted,
                pendingPermissions = emptySet(),
                lastSeenAtMs = System.currentTimeMillis(),
            )
        } ?: return
        onAuthorizationChanged(packageName, updated.toAuthState())
        onAppsUpdated()
    }

    fun denyApp(packageName: String) {
        val updated = repository.update(packageName) { rec ->
            rec.copy(
                status = AuthorizationStatus.DENIED,
                grantedPermissions = emptySet(),
                pendingPermissions = emptySet(),
            )
        } ?: return
        onAuthorizationChanged(packageName, updated.toAuthState())
        onAppsUpdated()
    }

    fun revokeApp(packageName: String) {
        val updated = repository.update(packageName) { rec ->
            rec.copy(
                status = AuthorizationStatus.REVOKED,
                grantedPermissions = emptySet(),
                pendingPermissions = emptySet(),
            )
        } ?: return
        onAuthorizationChanged(packageName, updated.toAuthState())
        onAppsUpdated()
    }

    fun setPermissionGranted(packageName: String, scope: PermissionScope, granted: Boolean) {
        val updated = repository.update(packageName) { rec ->
            val nextGranted = if (granted) rec.grantedPermissions + scope else rec.grantedPermissions - scope
            rec.copy(
                grantedPermissions = nextGranted,
                pendingPermissions = rec.pendingPermissions - scope,
            )
        } ?: return
        onAuthorizationChanged(packageName, updated.toAuthState())
        onAppsUpdated()
    }

    private fun RegisteredAppRecord.toAuthState() = AuthorizationStateModel(
        packageName = packageName,
        status = status,
        grantedPermissions = grantedPermissions,
        pendingPermissions = pendingPermissions,
    )
}
