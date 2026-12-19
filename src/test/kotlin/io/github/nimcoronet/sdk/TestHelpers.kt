package io.github.nimcoronet.sdk

import java.util.Base64

fun fakeJwt(payload: String): String {
    val header = Base64.getUrlEncoder().withoutPadding()
        .encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
    val body = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(payload.toByteArray())
    return "$header.$body.signature"
}

fun futureJwt(
    id: String = "u1",
    collectionId: String = "c1",
    type: String = "auth",
    expiresInSeconds: Long = 3600,
): String {
    val exp = System.currentTimeMillis() / 1000 + expiresInSeconds
    return fakeJwt("""{"id":"$id","collectionId":"$collectionId","type":"$type","exp":$exp}""")
}

fun expiredJwt(collectionId: String = "c1", type: String = "auth"): String {
    val exp = System.currentTimeMillis() / 1000 - 60
    return fakeJwt("""{"id":"u1","collectionId":"$collectionId","type":"$type","exp":$exp}""")
}
