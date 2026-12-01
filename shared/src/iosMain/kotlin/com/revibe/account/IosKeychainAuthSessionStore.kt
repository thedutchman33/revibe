@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.account

import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * iOS session storage in the system Keychain. The item is device-only and
 * readable after the first unlock so background sync can refresh a token while
 * the screen is locked. Nothing is written to the app container.
 *
 * CoreFoundation is used directly because Kotlin/Native does not expose
 * CFBridgingRetain/CFBridgingRelease on iOS.
 */
class IosKeychainAuthSessionStore(
    private val service: String = "com.revibe.account.session",
    private val account: String = "default",
) : AuthSessionStore {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun load(): StoredSession? = withContext(Dispatchers.Default) {
        val bytes = readItem() ?: return@withContext null
        runCatching { json.decodeFromString(StoredSession.serializer(), bytes.decodeToString()) }.getOrNull()
    }

    override suspend fun save(session: StoredSession) = withContext(Dispatchers.Default) {
        val payload = json.encodeToString(StoredSession.serializer(), session).encodeToByteArray()
        deleteItem()
        memScoped {
            val serviceRef = cfString(service)
            val accountRef = cfString(account)
            val dataRef = payload.toCFData()
            val query = CFDictionaryCreateMutable(null, 5, null, null)
            try {
                CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
                CFDictionaryAddValue(query, kSecAttrService, serviceRef)
                CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
                CFDictionaryAddValue(query, kSecValueData, dataRef)
                CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                check(SecItemAdd(query, null) == errSecSuccess) {
                    "Could not save the account session to the iOS Keychain."
                }
            } finally {
                serviceRef?.let { CFRelease(it) }
                accountRef?.let { CFRelease(it) }
                dataRef?.let { CFRelease(it) }
                query?.let { CFRelease(it) }
            }
        }
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.Default) {
        deleteItem()
        Unit
    }

    private fun readItem(): ByteArray? = memScoped {
        val serviceRef = cfString(service)
        val accountRef = cfString(account)
        val query = CFDictionaryCreateMutable(null, 5, null, null)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, serviceRef)
            CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            val result = alloc<COpaquePointerVar>()
            if (SecItemCopyMatching(query, result.ptr) != errSecSuccess) return@memScoped null
            val raw = result.value ?: return@memScoped null
            try {
                val count = CFDataGetLength(raw.reinterpret()).toInt()
                if (count <= 0) return@memScoped ByteArray(0)
                val source = CFDataGetBytePtr(raw.reinterpret()) ?: return@memScoped null
                val data = NSData.create(bytes = source.reinterpret(), length = count.toULong())
                data.toByteArray()
            } finally {
                CFRelease(raw)
            }
        } finally {
            serviceRef?.let { CFRelease(it) }
            accountRef?.let { CFRelease(it) }
            query?.let { CFRelease(it) }
        }
    }

    private fun deleteItem() {
        memScoped {
            val serviceRef = cfString(service)
            val accountRef = cfString(account)
            val query = CFDictionaryCreateMutable(null, 3, null, null)
            try {
                CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
                CFDictionaryAddValue(query, kSecAttrService, serviceRef)
                CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
                SecItemDelete(query)
            } finally {
                serviceRef?.let { CFRelease(it) }
                accountRef?.let { CFRelease(it) }
                query?.let { CFRelease(it) }
            }
        }
    }
}

private fun cfString(value: String): platform.CoreFoundation.CFStringRef? =
    CFStringCreateWithCString(null, value, kCFStringEncodingUTF8)

private fun ByteArray.toCFData(): platform.CoreFoundation.CFDataRef? {
    if (isEmpty()) return CFDataCreate(null, null, 0)
    return usePinned { pinned ->
        CFDataCreate(null, pinned.addressOf(0).reinterpret(), size.toLong())
    }
}

private fun NSData.toByteArray(): ByteArray {
    val count = length.toInt()
    if (count <= 0) return ByteArray(0)
    val source = bytes ?: return ByteArray(0)
    val output = ByteArray(count)
    output.usePinned { pinned -> memcpy(pinned.addressOf(0), source, count.toULong()) }
    return output
}
