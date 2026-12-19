package com.strongbox.vault

import android.database.Cursor
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

/**
 * SqlCipherPlugin — jembatan DB terkoordinasi oleh `NativeVaultSession` (CP-041.1).
 *
 * `openKeyHex` telah DIHAPUS. Seluruh operasi DB berjalan di bawah `sessionLock`
 * milik `NativeVaultSession`. (Di CP-041.2, `execute`/`query` generik akan
 * diganti sepenuhnya oleh `VaultDao` + `VaultDbPlugin`.)
 */
@CapacitorPlugin(name = "SqlCipher")
class SqlCipherPlugin : Plugin() {

    @PluginMethod
    fun close(call: PluginCall) {
        NativeVaultSession.lock()
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun isOpen(call: PluginCall) {
        call.resolve(JSObject().put("open", NativeVaultSession.isDbOpen()))
    }

    @PluginMethod
    fun flush(call: PluginCall) {
        NativeVaultSession.flush()
        call.resolve(JSObject().put("ok", true))
    }

    @PluginMethod
    fun attach(call: PluginCall) {
        val path = call.getString("path") ?: return call.reject("path required")
        val alias = call.getString("alias") ?: "remote"
        try {
            NativeVaultSession.attachRemote(context, path, alias)
            call.resolve(JSObject().put("ok", true))
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: SecurityException) {
            call.reject("path_not_allowed")
        } catch (_: IllegalArgumentException) {
            call.reject("bad_alias")
        } catch (_: Exception) {
            call.reject("attach_failed")
        }
    }

    @PluginMethod
    fun detach(call: PluginCall) {
        val alias = call.getString("alias") ?: "remote"
        try {
            NativeVaultSession.detachRemote(alias)
            call.resolve(JSObject().put("ok", true))
        } catch (_: IllegalArgumentException) {
            call.reject("bad_alias")
        } catch (_: Exception) {
            call.reject("detach_failed")
        }
    }

    @PluginMethod
    fun execute(call: PluginCall) {
        val sql = call.getString("sql") ?: return call.reject("sql required")
        val params = call.getArray("params", JSArray()) ?: JSArray()
        try {
            NativeVaultSession.withDatabase { d ->
                d.execSQL(sql, toArgs(params))
            }
            call.resolve(JSObject().put("ok", true))
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: Exception) {
            call.reject("execute_failed")
        }
    }

    @PluginMethod
    fun query(call: PluginCall) {
        val sql = call.getString("sql") ?: return call.reject("sql required")
        val params = call.getArray("params", JSArray()) ?: JSArray()
        try {
            val rows = NativeVaultSession.withDatabase { d ->
                val arr = JSArray()
                d.rawQuery(sql, toStringArgs(params)).use { c ->
                    val cols = c.columnNames
                    while (c.moveToNext()) {
                        val row = JSObject()
                        for (i in cols.indices) {
                            when (c.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> row.put(cols[i], null as Any?)
                                Cursor.FIELD_TYPE_INTEGER -> row.put(cols[i], c.getLong(i))
                                Cursor.FIELD_TYPE_FLOAT -> row.put(cols[i], c.getDouble(i))
                                else -> row.put(cols[i], c.getString(i))
                            }
                        }
                        arr.put(row)
                    }
                }
                arr
            }
            call.resolve(JSObject().put("rows", rows))
        } catch (_: NativeVaultSession.VaultLockedException) {
            call.reject("vault_locked")
        } catch (_: Exception) {
            call.reject("query_failed")
        }
    }

    private fun toArgs(arr: JSArray): Array<Any?> =
        Array(arr.length()) { i -> arr.opt(i).let { if (it == JSObject.NULL) null else it } }

    private fun toStringArgs(arr: JSArray): Array<String?> =
        Array(arr.length()) { i -> arr.opt(i)?.toString() }
}
