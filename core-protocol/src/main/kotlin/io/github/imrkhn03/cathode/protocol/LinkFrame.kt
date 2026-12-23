package io.github.imrkhn03.cathode.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class JpakeRound1(
    val gx1: String,
    val gx2: String,
    val proofX1: List<String>,
    val proofX2: List<String>,
)

@Serializable
data class JpakeRound2(
    val a: String,
    val proofX2s: List<String>,
)

@Serializable
enum class RejectReason {
    UNSUPPORTED_VERSION,
    BAD_MESSAGE,
    UNKNOWN_DEVICE,
    BAD_PROOF,
    WRONG_CODE,
    PAIRING_BUSY,
    PAIRING_LOCKED,
    TIMEOUT,
}

/** Frames on the wire. Everything except [Sealed] travels before the channel is authenticated. */
@Serializable
sealed interface LinkFrame {
    @Serializable
    @SerialName("pair-start")
    data class PairStart(val version: Int, val deviceName: String, val deviceTag: String = "") : LinkFrame

    @Serializable
    @SerialName("pair-round1")
    data class PairRound1(val round1: JpakeRound1) : LinkFrame

    @Serializable
    @SerialName("pair-round2")
    data class PairRound2(val round2: JpakeRound2) : LinkFrame

    @Serializable
    @SerialName("pair-confirm")
    data class PairConfirm(val macTag: String) : LinkFrame

    @Serializable
    @SerialName("pair-done")
    data class PairDone(val macTag: String) : LinkFrame

    @Serializable
    @SerialName("hello")
    data class SessionHello(
        val version: Int,
        val deviceId: String,
        val nonce: String,
        val ephemeralKey: String,
    ) : LinkFrame

    @Serializable
    @SerialName("challenge")
    data class SessionChallenge(val nonce: String, val ephemeralKey: String, val mac: String) : LinkFrame

    @Serializable
    @SerialName("proof")
    data class SessionProof(val mac: String) : LinkFrame

    @Serializable
    @SerialName("reject")
    data class Reject(val reason: RejectReason) : LinkFrame

    @Serializable
    @SerialName("sealed")
    data class Sealed(val payload: String) : LinkFrame
}
