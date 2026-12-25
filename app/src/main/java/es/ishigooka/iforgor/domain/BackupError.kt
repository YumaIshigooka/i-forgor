package es.ishigooka.iforgor.domain

/** Why a backup could not be read, written, parsed or accepted. */
enum class BackupError {
    READ_FAILED,
    WRITE_FAILED,
    TOO_LARGE,
    INVALID_FORMAT,
    INVALID_VERSION,
    OLDER_VERSION,
    NEWER_VERSION,
    INVALID_DATA,
}
