package com.riyadm.syncpipit.engine

import com.riyadm.syncpipit.core.model.ErrorKind
import com.riyadm.syncpipit.core.model.ErrorKind.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ErrorClassifierTest {
    private val table: List<Pair<ErrorKind, String>> = listOf(
        // Network
        HOST_NOT_FOUND to "couldn't list files: Propfind \"https://cloud.example.org/dav/\": dial tcp: lookup cloud.example.org: no such host",
        HOST_NOT_FOUND to "couldn't connect SSH: dial tcp: lookup nas.local: No address associated with hostname",
        HOST_NOT_FOUND to "couldn't connect SMB: dial tcp 192.168.1.20:445: connect: no route to host",
        HOST_NOT_FOUND to "java.net.UnknownHostException: Unable to resolve host \"cloud.example.org\": No address associated with hostname",
        NO_NETWORK to "Get \"https://www.googleapis.com/drive/v3/about\": dial tcp 142.250.1.95:443: connect: network is unreachable",
        NO_NETWORK to "couldn't connect SMB: dial tcp 192.168.1.20:445: connect: operation not permitted",
        TIMEOUT to "couldn't connect SSH: dial tcp 10.0.2.2:22: connect: connection refused",
        TIMEOUT to "java.net.ConnectException: Failed to connect to /10.0.2.2:8080",
        SERVER_ERROR to "read tcp 10.0.0.5:51234->10.0.0.1:445: read: connection reset by peer",
        SERVER_ERROR to "unexpected EOF",
        TIMEOUT to "couldn't connect SSH: dial tcp 10.0.0.9:22: i/o timeout",
        TIMEOUT to "Get \"https://api.box.com/2.0/users/me\": net/http: TLS handshake timeout",
        TIMEOUT to "context deadline exceeded (Client.Timeout exceeded while awaiting headers)",
        SERVER_ERROR to "HTTP error 503 (503 Service Unavailable) returned body: \"maintenance\"",
        SERVER_ERROR to "invalid character '<' looking for beginning of value",

        // Sign-in
        SIGN_IN_EXPIRED to "couldn't fetch token: invalid_grant: maybe token expired? - try refreshing with \"rclone config reconnect acc_1:\"",
        SIGN_IN_EXPIRED to "couldn't list files: 401 Unauthorized: \"Cannot authenticate over ajax calls\"",
        SIGN_IN_EXPIRED to "failed to parse private key file: x509: decryption password incorrect",
        SIGN_IN_EXPIRED to "InvalidAuthenticationToken: Lifetime validation failed, the token is expired.",
        SIGN_IN_EXPIRED to "expired_access_token/..",
        SIGN_IN_EXPIRED to "googleapi: Error 401: Invalid Credentials, authError",
        SIGN_IN_EXPIRED to "NewFs: couldn't connect SSH: ssh: handshake failed: ssh: unable to authenticate, attempted methods [none password], no supported methods remain",
        SIGN_IN_EXPIRED to "couldn't connect SMB: response error: The attempted logon is invalid. This is either due to a bad username or authentication information.",
        SIGN_IN_EXPIRED to "NewFs: ftpConnection Login: 530 Login incorrect.",
        SIGN_IN_EXPIRED to "couldn't login: Object (typically, node or user) not found",
        SIGN_IN_EXPIRED to "couldn't login: Multi-factor authentication required",
        SIGN_IN_EXPIRED to "this account requires a 2FA code. Can be provided with --protondrive-2fa=000000",
        SIGN_IN_EXPIRED to "didn't find section in config file (\"acc_1\")",
        SIGN_IN_EXPIRED to "operation error S3: ListObjectsV2, https response error StatusCode: 403, RequestID: x, api error InvalidAccessKeyId: The AWS access key Id you provided does not exist in our records.",
        SIGN_IN_EXPIRED to "api error SignatureDoesNotMatch: The request signature we calculated does not match",

        // Permissions
        ACCESS_DENIED to "googleapi: Error 403: The user does not have sufficient permissions for this file., insufficientFilePermissions",
        ACCESS_DENIED to "response error: {Access Denied} A process has requested access to an object but has not been granted those access rights.",
        ACCESS_DENIED to "Update failed: sftp: \"Permission denied\" (SSH_FX_PERMISSION_DENIED)",
        ACCESS_DENIED to "api error AccessDenied: Access Denied",
        ACCESS_DENIED to "HTTP error 403 (403 Forbidden) returned body: \"\"",
        ACCESS_DENIED to "config failed to refresh token: Error: Auth Error\nCode: \"\"\nDescription: No code returned by remote server: access_denied",
        // Not the account's sign-in: its other pairs must go on.
        ACCESS_DENIED to "didn't find section in config file (\"pair_1\")",
        ACCESS_DENIED to "no name in this folder could be decrypted: wrong password, or the folder holds unencrypted files",

        // Limits
        RATE_LIMITED to "googleapi: Error 403: User Rate Limit Exceeded. Rate of requests for user exceed configured project quota, userRateLimitExceeded",
        RATE_LIMITED to "googleapi: Error 429: Quota exceeded for quota metric 'Queries' and limit 'Queries per minute' of service 'drive.googleapis.com'",
        RATE_LIMITED to "HTTP error 429 (429 Too Many Requests) returned body: \"\"",
        RATE_LIMITED to "too_many_requests/..",
        RATE_LIMITED to "activityLimitReached: throttledRequest: The request has been throttled",
        RATE_LIMITED to "api error SlowDown: Please reduce your request rate.",
        RATE_LIMITED to "421 There are too many connections from your internet address.",
        QUOTA_FULL to "googleapi: Error 403: The user's Drive storage quota has been exceeded., storageQuotaExceeded",
        QUOTA_FULL to "googleapi: Error 403: The file limit for this shared drive has been exceeded., teamDriveFileLimitExceeded",
        QUOTA_FULL to "path/insufficient_space/..",
        QUOTA_FULL to "quotaLimitReached: Insufficient Space Available",
        QUOTA_FULL to "507 Insufficient Storage",
        QUOTA_FULL to "Error \"storage_limit_exceeded\" (403): Account storage limit reached",
        QUOTA_FULL to "pcloud error: User is over quota. (2008)",
        QUOTA_FULL to "Not enough quota",
        QUOTA_FULL to "response error: An operation failed because the disk was full.",
        QUOTA_FULL to "552 Requested file action aborted. Exceeded storage allocation",
        QUOTA_FULL to "write: disk quota exceeded",
        DEVICE_FULL to "multi-thread copy: failed to write: write /storage/emulated/0/a: no space left on device",
        FILE_TOO_LARGE to "HTTP error 413 (413 Request Entity Too Large) returned body: \"\"",
        FILE_TOO_LARGE to "api error EntityTooLarge: Your proposed upload exceeds the maximum allowed object size.",

        // Files and folders
        FILE_CHANGED to "another file appeared under this name",
        REMOTE_FOLDER_MISSING to "directory not found",
        REMOTE_FOLDER_MISSING to "object not found",
        REMOTE_FOLDER_MISSING to "couldn't initialize SMB: response error: {Network Name Not Found} The specified share name cannot be found on the remote server.",
        REMOTE_FOLDER_MISSING to "api error NoSuchBucket: The specified bucket does not exist",
        REMOTE_FOLDER_MISSING to "path/not_found/..",
        REMOTE_FOLDER_MISSING to "itemNotFound: The resource could not be found.",
        REMOTE_FOLDER_MISSING to "550 /none: No such file or directory",
        INVALID_NAME to "response error: The object name is invalid.",
        INVALID_NAME to "nameTooLong: the file name is too long",
        INVALID_NAME to "path/malformed_path/..",
        LOCAL_NOT_WRITABLE to "open /storage/1A2B-3C4D/Music/.a.mp3.syncpipit-part: permission denied",
        LOCAL_NOT_WRITABLE to "open /storage/1A2B-3C4D/a: read-only file system",
        FILE_CHANGED to "source file changed during the transfer: can't copy - source file is being updated (size changed from 10 to 12)",
        FILE_CHANGED to "a folder was removed while it was being listed",
        FILE_CHANGED to "local file: object not found",
        VERIFY_FAILED to "corrupted on transfer: md5 hashes differ src(Local file system at /) \"0cc1\" vs dst(Google drive root '') \"92eb\"",
        VERIFY_FAILED to "verification failed: sent 401 bytes but the remote has 0",

        // Identity
        CERTIFICATE to "Propfind \"https://nas:5006/\": tls: failed to verify certificate: x509: certificate signed by unknown authority",
        CERTIFICATE to "tls: failed to verify certificate: x509: certificate is valid for synology, not nas.local",
        CERTIFICATE to "tls: failed to verify certificate: x509: the server's certificate changed since you trusted it, now SHA-256 00ff",
        CERTIFICATE to "http: server gave HTTP response to HTTPS client",
        CERTIFICATE to "javax.net.ssl.SSLHandshakeException: java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.",
        CERTIFICATE to "ftp: server does not offer TLS: 502 Command not implemented",
        HOST_KEY to "couldn't connect SSH: ssh: handshake failed: sftp: host key mismatch for 10.0.0.5:22: server offered ssh-ed25519 key with fingerprint SHA256:abc; pinned fingerprints for this algorithm: SHA256:def -- if the server key has changed legitimately, clear host_keys",
        HOST_KEY to "ssh: handshake failed: ssh: no common algorithm for host key; client offered: [ssh-ed25519], server offered: [rsa-sha2-512]",

        CANCELLED to "context canceled",
        CANCELLED to "config failed to refresh token: oauth authentication was cancelled",
        UNKNOWN to "something entirely new",
    )

    @Test
    fun classifiesRealisticTexts() {
        val wrong = table.filter { (kind, text) -> ErrorClassifier.classify(text) != kind }
        assertEquals("", wrong.joinToString("\n") { (kind, text) -> "$kind but got ${ErrorClassifier.classify(text)}: $text" })
    }

    @Test
    fun ignoresFileNames() {
        assertEquals(TIMEOUT, ErrorClassifier.classify("Put \"https://x/dav/403 forbidden quota exceeded.txt\": i/o timeout"))
    }

    @Test
    fun removesSecrets() {
        val input = objectOf("parameters" to mapOf("pass" to "hunter22", "host" to "example.org"), "opt" to mapOf("result" to "123456", "obscure" to true))
        val text = ErrorClassifier.exception("bad value hunter22 for example.org with code 123456", input).error.detail
        assertEquals("bad value *** for example.org with code ***", text)
        for (secret in listOf(
            "Get \"https://user:s3cr3tpw@host/path\": EOF",
            "{\"access_token\":\"s3cr3tpw\",\"expires\":1}",
            "refresh_token=s3cr3tpw&grant_type=x",
            "Please go to the following link: http://127.0.0.1:53682/auth?state=s3cr3tpw",
            "Authorization: Bearer s3cr3tpw",
        )) assertFalse(secret, "s3cr3tpw" in Scrubber.scrub(secret))
    }
}
