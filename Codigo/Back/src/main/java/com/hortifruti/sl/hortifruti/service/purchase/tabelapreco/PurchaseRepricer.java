package com.hortifruti.sl.hortifruti.service.purchase.tabelapreco;

import com.hortifruti.sl.hortifruti.model.purchase.InvoiceProduct;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Reaplica a {@code TabelaPrecoCliente} CONFIRMADA de um cliente aos itens de compras já gravadas —
 * usado quando uma compra (ou um agrupamento inteiro) troca de cliente.
 *
 * <p>Cada compra usa a tabela vigente na <b>sua</b> data de compra (mesmo critério de {@code
 * PurchaseService#createManualPurchase}). Item cotado recebe o preço oficial; item não cotado, ou
 * data sem tabela vigente, mantém o preço atual — nunca se inventa preço. O total de cada compra
 * reajustada é recalculado a partir dos itens.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseRepricer {

  private final NotaPrecoOficialChecker notaPrecoOficialChecker;

  /**
   * @param repricedItems itens cujo preço mudou
   * @param purchasesWithoutPriceTable compras cuja data não é coberta por tabela confirmada do
   *     cliente (preços mantidos)
   */
  public record Result(int repricedItems, int purchasesWithoutPriceTable) {}

  public Result reprice(List<Purchase> purchases, Long clientId) {
    Map<LocalDate, Map<String, BigDecimal>> pricesByDate = new HashMap<>();
    int repricedItems = 0;
    int withoutTable = 0;
    for (Purchase purchase : purchases) {
      if (purchase.getPurchaseDate() == null) {
        withoutTable++;
        continue;
      }
      LocalDate day = purchase.getPurchaseDate().toLocalDate();
      Map<String, BigDecimal> prices =
          pricesByDate.computeIfAbsent(
              day, d -> notaPrecoOficialChecker.precosVigentesPorCodigoProduto(clientId, d));
      if (prices.isEmpty()) {
        withoutTable++;
        continue;
      }
      repricedItems += applyPrices(purchase, prices);
    }
    return new Result(repricedItems, withoutTable);
  }

  private int applyPrices(Purchase purchase, Map<String, BigDecimal> officialPrices) {
    List<InvoiceProduct> items =
        purchase.getInvoiceProducts() != null ? purchase.getInvoiceProducts() : List.of();
    int repriced = 0;
    for (InvoiceProduct item : items) {
      BigDecimal official = officialPrices.get(item.getCode());
      if (official != null && official.compareTo(item.getPrice()) != 0) {
        log.info(
            "Preço reajustado pela tabela do novo cliente na compra {}: produto={}, de {} para {}",
            purchase.getId(),
            item.getCode(),
            item.getPrice(),
            official);
        item.setPrice(official);
        repriced++;
      }
    }
    if (repriced > 0) {
      purchase.setTotal(
          items.stream()
              .map(item -> item.getPrice().multiply(item.getQuantity()))
              .reduce(BigDecimal.ZERO, BigDecimal::add));
    }
    return repriced;
  }
}
