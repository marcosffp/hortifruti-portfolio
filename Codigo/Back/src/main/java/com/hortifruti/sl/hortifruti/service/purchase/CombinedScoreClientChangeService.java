package com.hortifruti.sl.hortifruti.service.purchase;

import com.hortifruti.sl.hortifruti.exception.purchase.ClientException;
import com.hortifruti.sl.hortifruti.exception.purchase.CombinedScoreException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreClientChangeLog;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import com.hortifruti.sl.hortifruti.repository.purchase.ClientRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreClientChangeLogRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseRepository;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.PurchaseRepricer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Troca o cliente de um agrupamento, transferindo junto todas as compras vinculadas a ele.
 *
 * <p>Só é permitido enquanto o agrupamento nunca teve boleto nem NF gerados: esses documentos são
 * emitidos com os dados do cliente (sacado/destinatário), então trocar o cliente depois deixaria o
 * agrupamento apontando para um cliente diferente do que consta no documento fiscal/financeiro.
 * Inclui documentos já cancelados ({@code ourNumberSicoob}/{@code invoiceRef} continuam preenchidos
 * após o cancelamento), pelo mesmo motivo de rastreabilidade.
 *
 * <p>Tudo roda numa única transação com a linha do agrupamento travada ({@code SELECT ... FOR
 * UPDATE}, o mesmo lock que a emissão de boleto/NF usa no início do fluxo): a checagem de
 * documentos é refeita aqui no momento da operação, então um boleto/NF gerado em paralelo durante a
 * edição ou bloqueia a troca, ou espera ela terminar. Qualquer erro faz rollback completo —
 * agrupamento, compras e o registro de auditoria.
 *
 * <p>Os preços dos itens das compras vinculadas são recalculados pela tabela de preços do novo
 * cliente, cada compra pela tabela vigente na sua data (ver {@link PurchaseRepricer}). Se algum
 * preço mudou — ou se o novo cliente usa outro modo de preço (fixo/variável) — os produtos
 * agrupados e o valor total do agrupamento são remontados a partir das compras, do mesmo jeito que
 * na criação ({@link GroupedProductService}). Agrupamento sem compras vinculadas (boleto avulso)
 * não tem o que recalcular e fica como está.
 */
@Service
@AllArgsConstructor
public class CombinedScoreClientChangeService {

  private final CombinedScoreRepository combinedScoreRepository;
  private final ClientRepository clientRepository;
  private final PurchaseRepository purchaseRepository;
  private final CombinedScoreClientChangeLogRepository changeLogRepository;
  private final PurchaseRepricer purchaseRepricer;
  private final GroupedProductService groupedProductService;

  /** Resultado da troca: quantas compras foram transferidas e o efeito da tabela de preços. */
  public record Result(
      int transferredPurchases,
      int repricedItems,
      int purchasesWithoutPriceTable,
      BigDecimal newTotal) {}

  @Transactional
  public Result changeClient(Long combinedScoreId, Long newClientId, User actor) {
    CombinedScore combinedScore =
        combinedScoreRepository
            .findByIdForUpdate(combinedScoreId)
            .orElseThrow(
                () ->
                    new CombinedScoreException(
                        "Agrupamento com o ID " + combinedScoreId + " não encontrado."));

    ensureNoDocumentsGenerated(combinedScore);

    Long previousClientId = combinedScore.getClientId();
    if (Objects.equals(previousClientId, newClientId)) {
      throw new CombinedScoreException("O agrupamento já pertence a este cliente.");
    }

    Client newClient =
        clientRepository
            .findById(newClientId)
            .orElseThrow(
                () -> new ClientException("Cliente com ID " + newClientId + " não encontrado."));

    boolean pricingModeChanged =
        clientRepository
            .findById(previousClientId)
            .map(previous -> previous.isVariablePrice() != newClient.isVariablePrice())
            .orElse(false);

    BigDecimal previousTotal = combinedScore.getTotalValue();
    List<Purchase> purchases = purchaseRepository.findByCombinedScoreId(combinedScoreId);
    purchases.forEach(purchase -> purchase.setClient(newClient));
    PurchaseRepricer.Result repricing = purchaseRepricer.reprice(purchases, newClientId);
    purchaseRepository.saveAll(purchases);

    combinedScore.setClientId(newClientId);
    if (!purchases.isEmpty() && (repricing.repricedItems() > 0 || pricingModeChanged)) {
      groupedProductService.rebuildGroupedProducts(
          combinedScore, purchases, !newClient.isVariablePrice());
    }
    combinedScoreRepository.save(combinedScore);

    updateLastPurchaseDate(newClient, purchases);

    changeLogRepository.save(
        CombinedScoreClientChangeLog.builder()
            .combinedScoreId(combinedScoreId)
            .previousClientId(previousClientId)
            .newClientId(newClientId)
            .transferredPurchases(purchases.size())
            .repricedItems(repricing.repricedItems())
            .previousTotal(previousTotal)
            .newTotal(combinedScore.getTotalValue())
            .changedByUserId(actor != null ? actor.getId() : null)
            .changedByUsername(actor != null ? actor.getUsername() : null)
            .build());

    return new Result(
        purchases.size(),
        repricing.repricedItems(),
        repricing.purchasesWithoutPriceTable(),
        combinedScore.getTotalValue());
  }

  private void ensureNoDocumentsGenerated(CombinedScore combinedScore) {
    String documents = describeGeneratedDocuments(combinedScore);
    if (documents != null) {
      throw new CombinedScoreException(
          "Não é possível alterar o cliente: o agrupamento já possui " + documents + ".");
    }
  }

  /**
   * Descreve os documentos (boleto/NF) já gerados para o agrupamento — "boleto gerado", "nota
   * fiscal gerada" ou "boleto e nota fiscal gerados" — ou {@code null} se nenhum foi gerado. Conta
   * também documentos já cancelados. Reaproveitado pela troca de cliente de compra avulsa ({@link
   * PurchaseClientChangeService}) para que as duas regras nunca divirjam.
   */
  static String describeGeneratedDocuments(CombinedScore combinedScore) {
    boolean hasBillet = combinedScore.isHasBillet() || isFilled(combinedScore.getOurNumberSicoob());
    boolean hasInvoice = combinedScore.isHasInvoice() || isFilled(combinedScore.getInvoiceRef());
    if (hasBillet && hasInvoice) return "boleto e nota fiscal gerados";
    if (hasBillet) return "boleto gerado";
    if (hasInvoice) return "nota fiscal gerada";
    return null;
  }

  private static boolean isFilled(String value) {
    return value != null && !value.isBlank();
  }

  /**
   * O novo cliente passa a ter essas compras no histórico, então avança a "última compra" dele se
   * alguma delas for mais recente. O cliente anterior não é recalculado: o campo é só um marcador
   * de atividade, e retroceder exigiria varrer todas as compras dele.
   */
  private void updateLastPurchaseDate(Client newClient, List<Purchase> purchases) {
    purchases.stream()
        .map(Purchase::getCreatedAt)
        .filter(Objects::nonNull)
        .max(Comparator.naturalOrder())
        .map(LocalDateTime::toLocalDate)
        .filter(
            latest -> {
              LocalDate current = newClient.getLastPurchaseDate();
              return current == null || latest.isAfter(current);
            })
        .ifPresent(
            latest -> {
              newClient.setLastPurchaseDate(latest);
              clientRepository.save(newClient);
            });
  }
}
