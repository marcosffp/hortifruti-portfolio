package com.hortifruti.sl.hortifruti.service.purchase;

import com.hortifruti.sl.hortifruti.exception.purchase.ClientException;
import com.hortifruti.sl.hortifruti.exception.purchase.CombinedScoreException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreRecalculationLog;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import com.hortifruti.sl.hortifruti.model.purchase.Status;
import com.hortifruti.sl.hortifruti.repository.purchase.ClientRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRecalculationLogRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recalcula um agrupamento: refaz a busca das compras do período registrado na criação, ajusta os
 * vínculos (inclui compras novas, desvincula as que não atendem mais aos critérios) e remonta do
 * zero os produtos agrupados e o valor total a partir de todas as compras que ficaram vinculadas.
 *
 * <p>Critérios para uma compra pertencer ao agrupamento — os mesmos da criação ({@code
 * CombinedScoreService#createCombinedScore}): ser do cliente do agrupamento, ter a data dentro do
 * período (inclusivo nas duas pontas) e não pertencer a outro agrupamento existente. Compras de
 * outro agrupamento nunca são "roubadas" (contariam a mesma receita duas vezes) — só são informadas
 * no resultado. Desvincular apenas limpa {@code Purchase#combinedScoreId}: a compra, os itens, a
 * foto de comprovante ({@code imagemR2Key}) e o arquivo no R2 continuam intactos.
 *
 * <p>Só é permitido em agrupamento PENDENTE que nunca teve boleto nem NF gerados (inclusive
 * cancelados — mesma regra de {@link CombinedScoreClientChangeService}): esses documentos foram
 * emitidos com o valor e os itens atuais, e alterá-los deixaria o agrupamento divergente do
 * documento financeiro/fiscal.
 *
 * <p>Tudo roda numa única transação: a linha do agrupamento é travada ({@code SELECT ... FOR
 * UPDATE}, o mesmo lock usado na emissão de boleto/NF) e as checagens são refeitas aqui, no momento
 * da execução; as compras candidatas também são travadas. Qualquer erro faz rollback completo —
 * vínculos, produtos agrupados, total e o registro de auditoria. O PDF de notinhas é refeito ao
 * final se a composição mudou (ver {@link CombinedScorePhotoService#regeneratePhotosPdf}).
 */
@Service
@AllArgsConstructor
public class CombinedScoreRecalculationService {

  private final CombinedScoreRepository combinedScoreRepository;
  private final ClientRepository clientRepository;
  private final PurchaseRepository purchaseRepository;
  private final CombinedScoreRecalculationLogRepository recalculationLogRepository;
  private final GroupedProductService groupedProductService;
  private final CombinedScorePhotoService combinedScorePhotoService;

  /** Resultado do recálculo. */
  public record Result(
      List<Long> addedPurchaseIds,
      List<Long> removedPurchaseIds,
      int totalPurchases,
      int purchasesInOtherGroupings,
      BigDecimal previousTotal,
      BigDecimal newTotal) {}

  @Transactional
  public Result recalculate(Long combinedScoreId, User actor) {
    CombinedScore combinedScore =
        combinedScoreRepository
            .findByIdForUpdate(combinedScoreId)
            .orElseThrow(
                () ->
                    new CombinedScoreException(
                        "Agrupamento com o ID " + combinedScoreId + " não encontrado."));

    ensureCanRecalculate(combinedScore);

    Long clientId = combinedScore.getClientId();
    LocalDateTime start = combinedScore.getPeriodStart();
    LocalDateTime end = combinedScore.getPeriodEnd();

    Client client =
        clientRepository
            .findById(clientId)
            .orElseThrow(
                () -> new ClientException("Cliente com ID " + clientId + " não encontrado."));

    List<Purchase> candidates =
        purchaseRepository.findRecalculationCandidatesForUpdate(
            combinedScoreId, clientId, start, end);

    Set<Long> otherExistingGroupings = findOtherExistingGroupings(candidates, combinedScoreId);

    List<Purchase> finalPurchases = new ArrayList<>();
    List<Purchase> added = new ArrayList<>();
    List<Purchase> removed = new ArrayList<>();
    int inOtherGroupings = 0;

    for (Purchase purchase : candidates) {
      boolean linkedHere = Objects.equals(purchase.getCombinedScoreId(), combinedScoreId);
      boolean linkedElsewhere =
          !linkedHere
              && purchase.getCombinedScoreId() != null
              && otherExistingGroupings.contains(purchase.getCombinedScoreId());
      boolean matches = matchesCriteria(purchase, clientId, start, end);

      if (matches && !linkedElsewhere) {
        finalPurchases.add(purchase);
        if (!linkedHere) {
          added.add(purchase);
        }
      } else if (linkedHere) {
        removed.add(purchase);
      } else if (matches) {
        inOtherGroupings++;
      }
    }

    if (finalPurchases.isEmpty()) {
      throw new CombinedScoreException(
          "Não é possível recalcular: nenhuma compra do cliente foi encontrada no período do"
              + " agrupamento. Se o agrupamento não tem mais compras, cancele-o.");
    }

    added.forEach(purchase -> purchase.setCombinedScoreId(combinedScoreId));
    removed.forEach(purchase -> purchase.setCombinedScoreId(null));
    List<Purchase> changed = new ArrayList<>(added);
    changed.addAll(removed);
    if (!changed.isEmpty()) {
      purchaseRepository.saveAll(changed);
      purchaseRepository.flush();
    }

    BigDecimal previousTotal = combinedScore.getTotalValue();
    groupedProductService.rebuildGroupedProducts(
        combinedScore, finalPurchases, !client.isVariablePrice());
    combinedScoreRepository.save(combinedScore);

    if (!changed.isEmpty()) {
      combinedScorePhotoService.regeneratePhotosPdf(combinedScoreId);
    }

    List<Long> addedIds = added.stream().map(Purchase::getId).toList();
    List<Long> removedIds = removed.stream().map(Purchase::getId).toList();

    recalculationLogRepository.save(
        CombinedScoreRecalculationLog.builder()
            .combinedScoreId(combinedScoreId)
            .periodStart(start)
            .periodEnd(end)
            .addedPurchaseIds(joinIds(addedIds))
            .removedPurchaseIds(joinIds(removedIds))
            .totalPurchases(finalPurchases.size())
            .previousTotal(previousTotal)
            .newTotal(combinedScore.getTotalValue())
            .recalculatedByUserId(actor != null ? actor.getId() : null)
            .recalculatedByUsername(actor != null ? actor.getUsername() : null)
            .build());

    return new Result(
        addedIds,
        removedIds,
        finalPurchases.size(),
        inOtherGroupings,
        previousTotal,
        combinedScore.getTotalValue());
  }

  private void ensureCanRecalculate(CombinedScore combinedScore) {
    String documents = CombinedScoreClientChangeService.describeGeneratedDocuments(combinedScore);
    if (documents != null) {
      throw new CombinedScoreException(
          "Não é possível recalcular: o agrupamento já possui "
              + documents
              + ". O valor e os itens do agrupamento precisam continuar iguais aos do documento"
              + " emitido.");
    }
    if (combinedScore.getStatus() != Status.PENDENTE) {
      throw new CombinedScoreException(
          "Não é possível recalcular: só agrupamentos pendentes podem ser recalculados (status"
              + " atual: "
              + combinedScore.getStatus()
              + ").");
    }
    if (combinedScore.getPeriodStart() == null || combinedScore.getPeriodEnd() == null) {
      throw new CombinedScoreException(
          "Não é possível recalcular: este agrupamento não tem período de compras registrado"
              + " (foi criado antes desse registro existir ou é um boleto avulso).");
    }
  }

  /**
   * Agrupamentos (diferentes deste) que as candidatas referenciam e que ainda existem. Vínculo
   * órfão — apontando para um agrupamento já removido — não impede a inclusão, mesma leitura de
   * {@link PurchaseClientChangeService}.
   */
  private Set<Long> findOtherExistingGroupings(List<Purchase> candidates, Long combinedScoreId) {
    Set<Long> referenced =
        candidates.stream()
            .map(Purchase::getCombinedScoreId)
            .filter(Objects::nonNull)
            .filter(id -> !id.equals(combinedScoreId))
            .collect(Collectors.toSet());
    if (referenced.isEmpty()) {
      return Set.of();
    }
    return combinedScoreRepository.findAllById(referenced).stream()
        .map(CombinedScore::getId)
        .collect(Collectors.toSet());
  }

  private static boolean matchesCriteria(
      Purchase purchase, Long clientId, LocalDateTime start, LocalDateTime end) {
    LocalDateTime date = purchase.getPurchaseDate();
    return purchase.getClient() != null
        && Objects.equals(purchase.getClient().getId(), clientId)
        && date != null
        && !date.isBefore(start)
        && !date.isAfter(end);
  }

  private static String joinIds(List<Long> ids) {
    return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
  }
}
