package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.RejectReason

enum class LinkFailure(val reject: RejectReason) {
    UNSUPPORTED_VERSION(RejectReason.UNSUPPORTED_VERSION),
    BAD_MESSAGE(RejectReason.BAD_MESSAGE),
    UNKNOWN_DEVICE(RejectReason.UNKNOWN_DEVICE),
    BAD_PROOF(RejectReason.BAD_PROOF),
    WRONG_CODE(RejectReason.WRONG_CODE),
    PAIRING_BUSY(RejectReason.PAIRING_BUSY),
    PAIRING_LOCKED(RejectReason.PAIRING_LOCKED),
    TIMEOUT(RejectReason.TIMEOUT),
    ;

    companion object {
        fun of(reason: RejectReason): LinkFailure = entries.first { it.reject == reason }
    }
}

class LinkException(val failure: LinkFailure, message: String, cause: Throwable? = null) : Exception(message, cause)
