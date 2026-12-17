package com.hakan.tagasistan

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName

/**
 * Portföye eklenen aboneyi telefon rehberine, Google hesabının altına yazar (Google rehberiyle eşitlenir: telefon
 * değişse de kişi kaybolmaz). Hangi Google hesabı: rehberde en çok kişisi olan hesap. Google hesabı bulunamazsa
 * hiçbir şey yazılmaz; çağıran rehberin kendi "yeni kişi" ekranını açar ([insertIntent]), hesabı sürücü seçer.
 */
object ContactBook {
    private const val GOOGLE = "com.google"

    sealed class Result {
        /** Google hesabına yazıldı. */
        data class Saved(val account: String) : Result()
        /** Numara rehberde zaten var; [name] oradaki adı. */
        data class Exists(val name: String) : Result()
        /** Rehberde Google hesabı yok: kişi yazılmadı. */
        object NoGoogleAccount : Result()
        data class Failed(val why: String) : Result()
    }

    fun canWrite(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Numara rehberde kayıtlıysa oradaki ad. */
    fun nameOf(ctx: Context, phone: String): String? = try {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+$phone"))
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    } catch (_: Exception) { null }

    /** Rehberde en çok kişisi olan Google hesabı (yoksa null). */
    fun googleAccount(ctx: Context): String? = try {
        val counts = HashMap<String, Int>()
        ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts.ACCOUNT_NAME),
            "${ContactsContract.RawContacts.ACCOUNT_TYPE}=? AND ${ContactsContract.RawContacts.DELETED}=0", arrayOf(GOOGLE), null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { counts[it] = (counts[it] ?: 0) + 1 }
        }
        counts.maxByOrNull { it.value }?.key
    } catch (_: Exception) { null }

    fun save(ctx: Context, name: String, phone: String): Result {
        if (!canWrite(ctx)) return Result.Failed("rehber izni yok")
        nameOf(ctx, phone)?.let { return Result.Exists(it) }
        val account = googleAccount(ctx) ?: return Result.NoGoogleAccount
        return try {
            val ops = arrayListOf(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, GOOGLE)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, account).build(),
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(StructuredName.DISPLAY_NAME, name).build(),
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    .withValue(Phone.NUMBER, "+$phone")
                    .withValue(Phone.TYPE, Phone.TYPE_MOBILE).build(),
            )
            ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            Result.Saved(account)
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Rehberin kendi "yeni kişi" ekranı, ad ve numara dolu (hesabı sürücü seçer). */
    fun insertIntent(name: String, phone: String): Intent =
        Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
            .putExtra(ContactsContract.Intents.Insert.NAME, name)
            .putExtra(ContactsContract.Intents.Insert.PHONE, "+$phone")
}
