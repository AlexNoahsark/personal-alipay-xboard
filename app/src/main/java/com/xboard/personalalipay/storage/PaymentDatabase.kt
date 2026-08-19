package com.xboard.personalalipay.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(entities = [PaymentEventEntity::class], version = 1, exportSchema = false)
@TypeConverters(PaymentEventStatusConverter::class)
abstract class PaymentDatabase : RoomDatabase() {

    abstract fun paymentEventDao(): PaymentEventDao

    companion object {
        @Volatile
        private var instance: PaymentDatabase? = null

        fun getInstance(context: Context): PaymentDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PaymentDatabase::class.java,
                    "payment_events.db",
                ).build().also { instance = it }
            }
        }
    }
}
