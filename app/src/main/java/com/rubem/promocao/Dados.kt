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

    /** Grava a leitura sem tocar em nome e alvo; não grava se o link mudou enquanto a loja respondia. */
    @Query(
        "UPDATE Produto SET link = :link, ultimo = :preco, menor = MIN(:preco, IFNULL(menor, :preco)), " +
            "lidoEm = :agora, erro = NULL, avisado = :avisado WHERE id = :id AND link = :antes"
    )
    suspend fun gravarPreco(id: Long, antes: String, link: String, preco: Double, agora: Long, avisado: Double?)

    @Query("UPDATE Produto SET link = :link, erro = :erro WHERE id = :id AND link = :antes")
    suspend fun gravarLink(id: Long, antes: String, link: String, erro: String?)

    /** [link] nulo mantém o atual, que o app pode ter convertido enquanto o formulário estava aberto. */
    @Transaction
    suspend fun editar(id: Long, nome: String, link: String?, alvo: Double) {
        val p = um(id) ?: return
        atualizar(
            if (link == null || link == p.link) {
                p.copy(nome = nome, alvo = alvo, avisado = if (alvo == p.alvo) p.avisado else null)
            } else {
                Produto(id = id, nome = nome, link = link, alvo = alvo)
            }
        )
    }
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
