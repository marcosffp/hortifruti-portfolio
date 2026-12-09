package com.hortifruti.sl.hortifruti.repository.purchase;

import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseRepository extends JpaRepository<Purchase, Long> {
  Optional<Purchase> findTopByClientIdOrderByPurchaseDateDesc(Long clientId);

  // Soma real das compras do cliente — fonte da verdade para "Valor Total em Compras",
  // em vez de um contador mutável que pode dessincronizar (ver Client.totalPurchaseValue).
  @Query("SELECT COALESCE(SUM(p.total), 0) FROM Purchase p WHERE p.client.id = :clientId")
  BigDecimal sumTotalByClientId(@Param("clientId") Long clientId);

  // Conta os produtos de nota das compras do cliente numa única query (evita carregar a coleção
  // lazy invoiceProducts de cada compra, um N+1 no resumo do cliente).
  @Query("SELECT COUNT(ip) FROM InvoiceProduct ip WHERE ip.purchase.client.id = :clientId")
  long countInvoiceProductsByClientId(@Param("clientId") Long clientId);

  @Query(
      "SELECT new com.hortifruti.sl.hortifruti.repository.purchase.ClientPurchaseTotal(p.client.id,"
          + " COALESCE(SUM(p.total), 0)) FROM Purchase p GROUP BY p.client.id")
  List<ClientPurchaseTotal> sumTotalGroupedByClientId();

  List<Purchase> findByClientIdAndPurchaseDateBetween(
      Long clientId, LocalDateTime startDate, LocalDateTime endDate);

  List<Purchase> findByClientId(Long clientId);

  void deleteByCreatedAtBefore(LocalDateTime dateTime);

  Page<Purchase> findByClientIdOrderByPurchaseDateDesc(
      @Param("clientId") Long clientId, Pageable pageable);

  Page<Purchase> findByClientIdOrderByCreatedAtDesc(
      @Param("clientId") Long clientId, Pageable pageable);

  List<Purchase> findByIdIn(@Param("ids") List<Long> ids);

  Page<Purchase> findByPurchaseDateBetweenOrderByPurchaseDateDesc(
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate,
      Pageable pageable);

  List<Purchase> findByCreatedAtBetween(LocalDateTime startDate, LocalDateTime endDate);

  List<Purchase> findByCombinedScoreIdAndImagemR2KeyIsNotNull(Long combinedScoreId);

  List<Purchase> findByCombinedScoreId(Long combinedScoreId);

  /**
   * Busca a compra travando a linha (SELECT ... FOR UPDATE) até o fim da transação — usado na troca
   * de cliente de compra avulsa para serializar trocas concorrentes da mesma compra.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT p FROM Purchase p WHERE p.id = :id")
  Optional<Purchase> findByIdForUpdate(@Param("id") Long id);

  /**
   * Compras do cliente no período (inclusivo nas duas pontas) junto com as já vinculadas ao
   * agrupamento, travando as linhas (SELECT ... FOR UPDATE) até o fim da transação — usado pelo
   * recálculo do agrupamento ({@code CombinedScoreRecalculationService}) para que nenhuma dessas
   * compras mude de vínculo em paralelo enquanto a nova composição é montada.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "SELECT p FROM Purchase p WHERE p.combinedScoreId = :combinedScoreId OR (p.client.id ="
          + " :clientId AND p.purchaseDate BETWEEN :startDate AND :endDate) ORDER BY p.id")
  List<Purchase> findRecalculationCandidatesForUpdate(
      @Param("combinedScoreId") Long combinedScoreId,
      @Param("clientId") Long clientId,
      @Param("startDate") LocalDateTime startDate,
      @Param("endDate") LocalDateTime endDate);

  boolean existsByImagemR2Key(String imagemR2Key);

  /**
   * Desvincula todas as compras de um agrupamento excluído (ver {@code
   * CombinedScoreHardDeleteService#hardDeleteLocally}) — sem isso, {@code combinedScoreId} ficava
   * apontando para um {@code CombinedScore} que não existe mais (não há FK real no banco para
   * impedir isso) e essas compras nunca mais eram reconhecidas como "livres" para um novo
   * agrupamento.
   */
  @Modifying
  @Query(
      "UPDATE Purchase p SET p.combinedScoreId = NULL WHERE p.combinedScoreId = :combinedScoreId")
  void clearCombinedScoreId(@Param("combinedScoreId") Long combinedScoreId);
}
