package com.revibe.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSISO8601DateFormatWithFractionalSeconds
import platform.Foundation.NSISO8601DateFormatWithInternetDateTime
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.date
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970

@OptIn(ExperimentalForeignApi::class)
actual fun currentTimeMillis(): Long = (NSDate.date().timeIntervalSince1970 * 1_000.0).toLong()

@OptIn(ExperimentalForeignApi::class)
actual fun formatAddedDate(epochMillis: Long): String {
    val formatter = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        dateFormat = "MMM d, yyyy"
    }
    return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMillis / 1_000.0))
}

@OptIn(ExperimentalForeignApi::class)
actual fun isoToMillis(value: String): Long? {
    // PostgREST emits ISO-8601 with a timezone offset and either milli- or
    // microsecond precision. NSISO8601DateFormatter covers the common case;
    // the explicit formatters cover the wider fractional seconds Postgres uses.
    val iso = NSISO8601DateFormatter().apply {
        formatOptions = NSISO8601DateFormatWithInternetDateTime or
            NSISO8601DateFormatWithFractionalSeconds
    }
    iso.dateFromString(value)?.let { return (it.timeIntervalSince1970 * 1_000.0).toLong() }

    val fallback = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
    }
    for (pattern in listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXXXX",
    )) {
        fallback.dateFormat = pattern
        fallback.dateFromString(value)?.let {
            return (it.timeIntervalSince1970 * 1_000.0).toLong()
        }
    }
    return null
}

@OptIn(ExperimentalForeignApi::class)
actual fun millisToIso(value: Long): String {
    val formatter = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
        dateFormat = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
    }
    return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(value / 1_000.0))
}
