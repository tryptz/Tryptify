package android.database

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import java.io.Closeable

open class CursorIndexOutOfBoundsException(message: String) : IndexOutOfBoundsException(message)
open class SQLException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)

interface Cursor : Closeable {
    val count: Int
    val position: Int
    val columnCount: Int
    val columnNames: Array<String>
    val isClosed: Boolean
    val isFirst: Boolean
    val isLast: Boolean
    val isBeforeFirst: Boolean
    val isAfterLast: Boolean
    val extras: Bundle

    fun move(offset: Int): Boolean
    fun moveToPosition(position: Int): Boolean
    fun moveToFirst(): Boolean
    fun moveToLast(): Boolean
    fun moveToNext(): Boolean
    fun moveToPrevious(): Boolean
    fun getColumnIndex(columnName: String): Int
    fun getColumnIndexOrThrow(columnName: String): Int
    fun getColumnName(columnIndex: Int): String
    fun getString(columnIndex: Int): String?
    fun getInt(columnIndex: Int): Int
    fun getLong(columnIndex: Int): Long
    fun getShort(columnIndex: Int): Short
    fun getFloat(columnIndex: Int): Float
    fun getDouble(columnIndex: Int): Double
    fun getBlob(columnIndex: Int): ByteArray?
    fun getType(columnIndex: Int): Int
    fun isNull(columnIndex: Int): Boolean

    companion object {
        const val FIELD_TYPE_NULL = 0
        const val FIELD_TYPE_INTEGER = 1
        const val FIELD_TYPE_FLOAT = 2
        const val FIELD_TYPE_STRING = 3
        const val FIELD_TYPE_BLOB = 4
    }
}

/** Rows held in memory. */
open class MatrixCursor(override val columnNames: Array<String>, initialCapacity: Int = 16) : Cursor {
    private val rows = ArrayList<Array<Any?>>(initialCapacity)
    override var position: Int = -1
        protected set
    override var isClosed: Boolean = false
        protected set
    override val count: Int get() = rows.size
    override val columnCount: Int get() = columnNames.size
    override val isFirst: Boolean get() = position == 0 && count > 0
    override val isLast: Boolean get() = position == count - 1 && count > 0
    override val isBeforeFirst: Boolean get() = count == 0 || position == -1
    override val isAfterLast: Boolean get() = count == 0 || position == count
    override val extras: Bundle get() = Bundle()

    fun addRow(columnValues: Array<out Any?>) {
        require(columnValues.size == columnNames.size) {
            "columnNames.length = ${columnNames.size}, columnValues.length = ${columnValues.size}"
        }
        rows += Array(columnValues.size) { columnValues[it] }
    }

    fun addRow(columnValues: Iterable<*>) = addRow(columnValues.toList().toTypedArray())
    fun newRow(): RowBuilder = RowBuilder(arrayOfNulls<Any?>(columnNames.size).also { rows += it })

    inner class RowBuilder internal constructor(private val row: Array<Any?>) {
        private var next = 0
        fun add(columnValue: Any?): RowBuilder = apply { row[next++] = columnValue }
        fun add(columnName: String, value: Any?): RowBuilder = apply { getColumnIndex(columnName).let { if (it >= 0) row[it] = value } }
    }

    override fun move(offset: Int): Boolean = moveToPosition(position + offset)
    override fun moveToFirst(): Boolean = moveToPosition(0)
    override fun moveToLast(): Boolean = moveToPosition(count - 1)
    override fun moveToNext(): Boolean = moveToPosition(position + 1)
    override fun moveToPrevious(): Boolean = moveToPosition(position - 1)
    override fun moveToPosition(position: Int): Boolean {
        if (position >= count) {
            this.position = count
            return false
        }
        if (position < 0) {
            this.position = -1
            return false
        }
        this.position = position
        return true
    }

    override fun getColumnIndex(columnName: String): Int {
        // "table.column" is found by its last part, as in Android.
        val name = columnName.substringAfterLast('.')
        return columnNames.indexOfFirst { it.equals(name, ignoreCase = true) }
    }

    override fun getColumnIndexOrThrow(columnName: String): Int = getColumnIndex(columnName).also {
        require(it >= 0) { "column '$columnName' does not exist. Available columns: ${columnNames.toList()}" }
    }

    override fun getColumnName(columnIndex: Int): String = columnNames[columnIndex]

    private fun cell(column: Int): Any? {
        if (column !in columnNames.indices) throw CursorIndexOutOfBoundsException("Requested column: $column, # of columns: $columnCount")
        if (position < 0) throw CursorIndexOutOfBoundsException("Before first row.")
        if (position >= count) throw CursorIndexOutOfBoundsException("After last row.")
        return rows[position][column]
    }

    override fun getString(columnIndex: Int): String? = cell(columnIndex)?.toString()
    override fun getInt(columnIndex: Int): Int = number(columnIndex)?.toInt() ?: 0
    override fun getLong(columnIndex: Int): Long = number(columnIndex)?.toLong() ?: 0L
    override fun getShort(columnIndex: Int): Short = number(columnIndex)?.toShort() ?: 0
    override fun getFloat(columnIndex: Int): Float = number(columnIndex)?.toFloat() ?: 0f
    override fun getDouble(columnIndex: Int): Double = number(columnIndex)?.toDouble() ?: 0.0
    override fun getBlob(columnIndex: Int): ByteArray? = cell(columnIndex) as ByteArray?
    override fun isNull(columnIndex: Int): Boolean = cell(columnIndex) == null

    private fun number(column: Int): Number? = when (val value = cell(column)) {
        null -> null
        is Number -> value
        is Boolean -> if (value) 1 else 0
        else -> value.toString().let { it.toLongOrNull() ?: it.toDouble() }
    }

    override fun getType(columnIndex: Int): Int = when (cell(columnIndex)) {
        null -> Cursor.FIELD_TYPE_NULL
        is ByteArray -> Cursor.FIELD_TYPE_BLOB
        is Float, is Double -> Cursor.FIELD_TYPE_FLOAT
        is Long, is Int, is Short, is Byte -> Cursor.FIELD_TYPE_INTEGER
        else -> Cursor.FIELD_TYPE_STRING
    }

    override fun close() { isClosed = true }
}

abstract class ContentObserver(private val handler: Handler?) {
    open fun deliverSelfNotifications(): Boolean = false
    open fun onChange(selfChange: Boolean) = Unit
    open fun onChange(selfChange: Boolean, uri: Uri?) = onChange(selfChange)

    fun dispatchChange(selfChange: Boolean, uri: Uri?) {
        if (handler == null) onChange(selfChange, uri) else handler.post { onChange(selfChange, uri) }
    }
}
