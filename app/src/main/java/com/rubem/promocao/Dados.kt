package com.rubem.promocao

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Produto(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nome: String,
    val link: String,
    val alvo: Double,
    val ultimo: Double? = null,
    val menor: Double? = null,
    val lidoEm: Long? = null,
    val erro: String? = null,
    val avisado: Double? = null,
)

@Dao
interface ProdutoDao {
    @Query("SELECT * FROM Produto ORDER BY id DESC") fun observar(): Flow<List<Produto>>
    @Query("SELECT * FROM Produto") suspend fun todos(): List<Produto>
    @Query("SELECT * FROM Produto WHERE id = :id") suspend fun um(id: Long): Produto?
    @Insert suspend fun inserir(p: Produto): Long
    @Update suspend fun atualizar(p: Produto)
    @Delete suspend fun apagar(p: Produto)
}

@Database(entities = [Produto::class], version = 1, exportSchema = false)
abstract class Banco : RoomDatabase() {
    abstract fun produtos(): ProdutoDao

    companion object {
        @Volatile private var instancia: Banco? = null
        fun abrir(c: Context): Banco = instancia ?: synchronized(this) {
            instancia ?: Room.databaseBuilder(c.applicationContext, Banco::class.java, "promocao.db")
                .build().also { instancia = it }
        }
    }
}
