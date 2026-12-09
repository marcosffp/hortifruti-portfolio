package com.hortifruti.sl.hortifruti.service.purchase;

import com.hortifruti.sl.hortifruti.exception.purchase.ClientException;
import com.hortifruti.sl.hortifruti.exception.purchase.PurchaseException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import com.hortifruti.sl.hortifruti.model.purchase.PurchaseClientChangeLog;
import com.hortifruti.sl.hortifruti.repository.purchase.ClientRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseClientChangeLogRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseRepository;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.PurchaseRepricer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Troca o cliente de uma compra que não está vinculada a nenhum agrupamento.
 *
 * <p>Boleto e NF só existem no nível do agrupamento ({@link CombinedScore}), então a regra depende
 * do contexto da compra:
 *
 * <ul>
 *   <li><b>Vinculada a um agrupamento</b>: a troca é recusada aqui. Se o agrupamento já tem boleto
 *       ou NF (inclusive cancelados), o motivo informado é o documento — mesma regra de {@link
 *       CombinedScoreClientChangeService}; caso contrário, o usuário é orientado a usar "Editar
 *       agrupamento", que transfere o agrupamento e todas as compras juntas. Trocar só uma compra
 *       deixaria o agrupamento (e seus totais) apontando para um cliente diferente das compras que
 *       o compõem.
 *   <li><b>Sem agrupamento</b>: não há boleto nem NF possíveis, então a troca é feita diretamente
 *       na compra.
 * </ul>
 *
 * <p>Ao trocar, os preços dos itens são recalculados pela tabela de preços do novo cliente — ver
 * {@link PurchaseRepricer}.
 *
 * <p>Roda numa única transação com a linha da compra travada; qualquer erro faz rollback completo
 * (compra e registro de auditoria).
 */
@Service
@AllArgsConstructor
public class PurchaseClientChangeService {

  /** Resultado da troca: a compra atualizada e o efeito da tabela de preços do novo cliente. */
  public record Result(Purchase purchase, int repricedItems, boolean newClientHasPriceTable) {}

  private final PurchaseRepository purchaseRepository;
  private final CombinedScoreRepository combinedScoreRepository;
  private final ClientRepository clientRepository;
  private final PurchaseClientChangeLogRepository changeLogRepository;
  private final PurchaseRepricer purchaseRepricer;

  @Transactional
  public Result changeClient(Long purchaseId, Long newClientId, User actor) {
    Purchase purchase =
        purchaseRepository
            .findByIdForUpdate(purchaseId)
            .orElseThrow(
                () -> new PurchaseException("Compra não encontrada com o ID: " + purchaseId));

    ensureNotGrouped(purchase);

    Long previousClientId = purchase.getClient().getId();
    if (Objects.equals(previousClientId, newClientId)) {
      throw new PurchaseException("A compra já pertence a este cliente.");
    }

    Client newClient =
        clientRepository
            .findById(newClientId)
            .orElseThrow(
                () -> new ClientException("Cliente com ID " + newClientId + " não encontrado."));

    BigDecimal previousTotal = purchase.getTotal();
    purchase.setClient(newClient);

    PurchaseRepricer.Result repricing = purchaseRepricer.reprice(List.of(purchase), newClientId);
    int repricedItems = repricing.repricedItems();

    Purchase saved = purchaseRepository.save(purchase);

    updateLastPurchaseDate(newClient, purchase);

    changeLogRepository.save(
        PurchaseClientChangeLog.builder()
            .purchaseId(purchaseId)
            .previousClientId(previousClientId)
            .newClientId(newClientId)
            .repricedItems(repricedItems)
            .previousTotal(previousTotal)
            .newTotal(saved.getTotal())
            .changedByUserId(actor != null ? actor.getId() : null)
            .changedByUsername(actor != null ? actor.getUsername() : null)
            .build());

    return new Result(saved, repricedItems, repricing.purchasesWithoutPriceTable() == 0);
  }

  private void ensureNotGrouped(Purchase purchase) {
    Long combinedScoreId = purchase.getCombinedScoreId();
    if (combinedScoreId == null) {
      return;
    }
    // Vínculo órfão (agrupamento já removido) é tratado como compra avulsa — o hard delete limpa
    // esse campo, então só sobra em dados antigos.
    Optional<CombinedScore> combinedScore = combinedScoreRepository.findById(combinedScoreId);
    if (combinedScore.isEmpty()) {
      return;
    }
    CombinedScore score = combinedScore.get();
    String label = "#" + score.getId();
    String documents = CombinedScoreClientChangeService.describeGeneratedDocuments(score);
    if (documents != null) {
      throw new PurchaseException(
          "Não é possível alterar o cliente: esta compra está vinculada ao agrupamento "
              + label
              + ", que já possui "
              + documents
              + ".");
    }
    throw new PurchaseException(
        "Esta compra está vinculada ao agrupamento "
            + label
            + ". Para trocar o cliente, use \"Editar agrupamento\", que transfere o agrupamento e"
            + " todas as compras vinculadas juntas.");
  }

  /** Avança a "última compra" do novo cliente se esta compra for mais recente. */
  private void updateLastPurchaseDate(Client newClient, Purchase purchase) {
    if (purchase.getCreatedAt() == null) {
      return;
    }
    LocalDate purchaseDay = purchase.getCreatedAt().toLocalDate();
    LocalDate current = newClient.getLastPurchaseDate();
    if (current == null || purchaseDay.isAfter(current)) {
      newClient.setLastPurchaseDate(purchaseDay);
      clientRepository.save(newClient);
    }
  }
}
