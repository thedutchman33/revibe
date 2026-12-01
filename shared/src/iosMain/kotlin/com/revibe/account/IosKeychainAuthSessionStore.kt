@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.account

import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFBridgingRelease
import platform.CoreFoundation.CFBridgingRetain
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFBooleanTrue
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
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer

/**
 * iOS session storage in the system Keychain. The item is device-only and
 * readable after the first unlock so background sync can refresh a token while
 * the screen is locked. Nothing is written to the app container.
 */
class IosKeychainAuthSessionStore(
    private val service: String = "com.revibe.account.session",
    private val account: String = "default",
) : AuthSessionStore {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun load(): StoredSession? = withContext(Dispatchers.IO) {
        val bytes = readItem() ?: return@withContext null
        runCatching { json.decodeFromString(StoredSession.serializer(), bytes.decodeToString()) }.getOrNull()
    }

    override suspend fun save(session: StoredSession) = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(StoredSession.serializer(), session).encodeToByteArray()
        deleteItem()
        memScoped {
            val serviceRef = CFBridgingRetain(service)
            val accountRef = CFBridgingRetain(account)
            val dataRef = CFBridgingRetain(payload.toNSData())
            val query = CFDictionaryCreateMutable(null, 6, null, null)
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

    override suspend fun clear() = withContext(Dispatchers.IO) {
        deleteItem()
        Unit
    }

    private fun readItem(): ByteArray? = memScoped {
        val serviceRef = CFBridgingRetain(service)
        val accountRef = CFBridgingRetain(account)
        val query = CFDictionaryCreateMutable(null, 5, null, null)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, serviceRef)
            CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            val result = alloc<COpaquePointerVar>()
            val status = SecItemCopyMatching(query, result.ptr)
            if (status != errSecSuccess) return@memScoped null
            val data = result.value?.let { CFBridgingRelease(it) as? NSData } ?: return@memScoped null
            data.toByteArray()
        } finally {
            serviceRef?.let { CFRelease(it) }
            accountRef?.let { CFRelease(it) }
            query?.let { CFRelease(it) }
        }
    }

    private fun deleteItem() {
        memScoped {
            val serviceRef = CFBridgingRetain(service)
            val accountRef = CFBridgingRetain(account)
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

private fun ByteArray.toNSData(): NSData = memScoped {
    val buffer = allocArray<ByteVar>(size.coerceAtLeast(1))
    for (index in indices) buffer[index] = this@toNSData[index]
    NSData.create(bytes = buffer, length = size.toULong())
}

private fun NSData.toByteArray(): ByteArray {
    val count = length.toInt()
    if (count <= 0) return ByteArray(0)
    val pointer: CPointer<ByteVar> = bytes?.reinterpret() ?: return ByteArray(0)
    return ByteArray(count) { index -> pointer[index] }
}
