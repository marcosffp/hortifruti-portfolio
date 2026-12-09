package com.hortifruti.sl.hortifruti.service.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hortifruti.sl.hortifruti.exception.purchase.ClientException;
import com.hortifruti.sl.hortifruti.exception.purchase.CombinedScoreException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreClientChangeLog;
import com.hortifruti.sl.hortifruti.model.purchase.GroupedProduct;
import com.hortifruti.sl.hortifruti.model.purchase.InvoiceProduct;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import com.hortifruti.sl.hortifruti.repository.purchase.ClientRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreClientChangeLogRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseRepository;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.NotaPrecoOficialChecker;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.PurchaseRepricer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CombinedScoreClientChangeServiceTest {

  @Mock private CombinedScoreRepository combinedScoreRepository;
  @Mock private ClientRepository clientRepository;
  @Mock private PurchaseRepository purchaseRepository;
  @Mock private CombinedScoreClientChangeLogRepository changeLogRepository;
  @Mock private NotaPrecoOficialChecker notaPrecoOficialChecker;

  private CombinedScoreClientChangeService service;
  private User actor;

  @BeforeEach
  void setUp() {
    service =
        new CombinedScoreClientChangeService(
            combinedScoreRepository,
            clientRepository,
            purchaseRepository,
            changeLogRepository,
            new PurchaseRepricer(notaPrecoOficialChecker),
            new GroupedProductService());
    actor = new User();
    actor.setId(7L);
    actor.setUsername("operador");
  }

  private CombinedScore score() {
    return CombinedScore.builder().id(10L).clientId(1L).totalValue(BigDecimal.TEN).build();
  }

  @Test
  void transfereAgrupamentoEComprasParaNovoCliente() {
    CombinedScore score = score();
    Client oldClient = Client.builder().id(1L).build();
    Client newClient = Client.builder().id(2L).lastPurchaseDate(LocalDate.of(2026, 1, 1)).build();
    Purchase p1 = Purchase.builder().id(100L).client(oldClient).combinedScoreId(10L).build();
    p1.setCreatedAt(LocalDateTime.of(2026, 3, 5, 10, 0));
    Purchase p2 = Purchase.builder().id(101L).client(oldClient).combinedScoreId(10L).build();
    p2.setCreatedAt(LocalDateTime.of(2026, 2, 1, 10, 0));

    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(purchaseRepository.findByCombinedScoreId(10L)).thenReturn(List.of(p1, p2));

    service.changeClient(10L, 2L, actor);

    assertThat(score.getClientId()).isEqualTo(2L);
    assertThat(p1.getClient()).isSameAs(newClient);
    assertThat(p2.getClient()).isSameAs(newClient);
    assertThat(newClient.getLastPurchaseDate()).isEqualTo(LocalDate.of(2026, 3, 5));

    ArgumentCaptor<CombinedScoreClientChangeLog> log =
        ArgumentCaptor.forClass(CombinedScoreClientChangeLog.class);
    verify(changeLogRepository).save(log.capture());
    assertThat(log.getValue().getPreviousClientId()).isEqualTo(1L);
    assertThat(log.getValue().getNewClientId()).isEqualTo(2L);
    assertThat(log.getValue().getTransferredPurchases()).isEqualTo(2);
    assertThat(log.getValue().getChangedByUserId()).isEqualTo(7L);
    assertThat(log.getValue().getChangedByUsername()).isEqualTo("operador");
  }

  private Purchase purchaseWithItems(
      long id, Client client, LocalDate date, InvoiceProduct... items) {
    Purchase purchase =
        Purchase.builder()
            .id(id)
            .client(client)
            .combinedScoreId(10L)
            .purchaseDate(date.atStartOfDay())
            .invoiceProducts(new ArrayList<>())
            .build();
    BigDecimal total = BigDecimal.ZERO;
    for (InvoiceProduct item : items) {
      item.setPurchase(purchase);
      purchase.getInvoiceProducts().add(item);
      total = total.add(item.getPrice().multiply(item.getQuantity()));
    }
    purchase.setTotal(total);
    purchase.setCreatedAt(date.atTime(10, 0));
    return purchase;
  }

  private static InvoiceProduct item(String code, String price, String quantity) {
    return InvoiceProduct.builder()
        .code(code)
        .name("PRODUTO " + code)
        .unitType("KG")
        .price(new BigDecimal(price))
        .quantity(new BigDecimal(quantity))
        .build();
  }

  @Test
  void recalculaPrecosDasComprasERemontaProdutosAgrupados() {
    Client oldClient = Client.builder().id(1L).variablePrice(true).build();
    Client newClient = Client.builder().id(2L).variablePrice(true).build();
    LocalDate marco = LocalDate.of(2026, 3, 5);
    LocalDate abril = LocalDate.of(2026, 4, 2);
    InvoiceProduct tomateMarco = item("100", "5.00", "4");
    InvoiceProduct alfaceMarco = item("200", "3.00", "10");
    InvoiceProduct tomateAbril = item("100", "5.00", "6");
    Purchase p1 = purchaseWithItems(100L, oldClient, marco, tomateMarco, alfaceMarco);
    Purchase p2 = purchaseWithItems(101L, oldClient, abril, tomateAbril);

    CombinedScore score = score();
    score.setTotalValue(new BigDecimal("80.00"));
    GroupedProduct antigo =
        GroupedProduct.builder().code("100").totalValue(new BigDecimal("80.00")).build();
    score.setGroupedProducts(new ArrayList<>(List.of(antigo)));

    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(clientRepository.findById(1L)).thenReturn(Optional.of(oldClient));
    when(purchaseRepository.findByCombinedScoreId(10L)).thenReturn(List.of(p1, p2));
    // Março tem tabela (tomate a 6.00); abril não tem tabela vigente.
    when(notaPrecoOficialChecker.precosVigentesPorCodigoProduto(2L, marco))
        .thenReturn(Map.of("100", new BigDecimal("6.00")));
    when(notaPrecoOficialChecker.precosVigentesPorCodigoProduto(2L, abril)).thenReturn(Map.of());

    CombinedScoreClientChangeService.Result result = service.changeClient(10L, 2L, actor);

    assertThat(tomateMarco.getPrice()).isEqualByComparingTo("6.00");
    assertThat(alfaceMarco.getPrice()).isEqualByComparingTo("3.00");
    assertThat(tomateAbril.getPrice()).isEqualByComparingTo("5.00");
    assertThat(p1.getTotal()).isEqualByComparingTo("54.00");
    assertThat(p2.getTotal()).isEqualByComparingTo("30.00");

    // 4 * 6.00 + 10 * 3.00 + 6 * 5.00
    assertThat(score.getTotalValue()).isEqualByComparingTo("84.00");
    assertThat(score.getGroupedProducts()).doesNotContain(antigo).hasSize(2);
    assertThat(score.getGroupedProducts()).allMatch(gp -> gp.getCombinedScore() == score);

    assertThat(result.repricedItems()).isEqualTo(1);
    assertThat(result.purchasesWithoutPriceTable()).isEqualTo(1);
    assertThat(result.newTotal()).isEqualByComparingTo("84.00");

    ArgumentCaptor<CombinedScoreClientChangeLog> log =
        ArgumentCaptor.forClass(CombinedScoreClientChangeLog.class);
    verify(changeLogRepository).save(log.capture());
    assertThat(log.getValue().getRepricedItems()).isEqualTo(1);
    assertThat(log.getValue().getPreviousTotal()).isEqualByComparingTo("80.00");
    assertThat(log.getValue().getNewTotal()).isEqualByComparingTo("84.00");
  }

  @Test
  void semReajusteNemMudancaDeModoMantemProdutosAgrupados() {
    Client oldClient = Client.builder().id(1L).variablePrice(false).build();
    Client newClient = Client.builder().id(2L).variablePrice(false).build();
    LocalDate marco = LocalDate.of(2026, 3, 5);
    Purchase p1 = purchaseWithItems(100L, oldClient, marco, item("100", "5.00", "4"));

    CombinedScore score = score();
    GroupedProduct existente = GroupedProduct.builder().code("100").build();
    score.setGroupedProducts(new ArrayList<>(List.of(existente)));

    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(clientRepository.findById(1L)).thenReturn(Optional.of(oldClient));
    when(purchaseRepository.findByCombinedScoreId(10L)).thenReturn(List.of(p1));
    when(notaPrecoOficialChecker.precosVigentesPorCodigoProduto(2L, marco))
        .thenReturn(Map.of("100", new BigDecimal("5.00")));

    CombinedScoreClientChangeService.Result result = service.changeClient(10L, 2L, actor);

    assertThat(result.repricedItems()).isZero();
    assertThat(score.getGroupedProducts()).containsExactly(existente);
    assertThat(score.getTotalValue()).isEqualByComparingTo(BigDecimal.TEN);
  }

  @Test
  void mudancaDeModoDePrecoRemontaProdutosAgrupados() {
    Client oldClient = Client.builder().id(1L).variablePrice(true).build();
    Client newClient = Client.builder().id(2L).variablePrice(false).build();
    LocalDate marco = LocalDate.of(2026, 3, 5);
    Purchase p1 = purchaseWithItems(100L, oldClient, marco, item("100", "5.00", "4"));

    CombinedScore score = score();
    GroupedProduct existente = GroupedProduct.builder().code("100").build();
    score.setGroupedProducts(new ArrayList<>(List.of(existente)));

    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(clientRepository.findById(1L)).thenReturn(Optional.of(oldClient));
    when(purchaseRepository.findByCombinedScoreId(10L)).thenReturn(List.of(p1));

    service.changeClient(10L, 2L, actor);

    assertThat(score.getGroupedProducts()).doesNotContain(existente).hasSize(1);
    assertThat(score.getTotalValue()).isEqualByComparingTo("20.00");
  }

  @Test
  void agrupamentoSemComprasNaoEhRecalculado() {
    Client newClient = Client.builder().id(2L).build();
    CombinedScore score = score();
    GroupedProduct coringa = GroupedProduct.builder().code("001").build();
    score.setGroupedProducts(new ArrayList<>(List.of(coringa)));

    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(purchaseRepository.findByCombinedScoreId(10L)).thenReturn(List.of());

    service.changeClient(10L, 2L, actor);

    assertThat(score.getGroupedProducts()).containsExactly(coringa);
    assertThat(score.getTotalValue()).isEqualByComparingTo(BigDecimal.TEN);
  }

  @Test
  void bloqueiaQuandoHaBoletoGerado() {
    CombinedScore score = score();
    score.setHasBillet(true);
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.changeClient(10L, 2L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("boleto");
    verify(purchaseRepository, never()).saveAll(any());
    verify(changeLogRepository, never()).save(any());
  }

  @Test
  void bloqueiaQuandoHaNotaFiscalMesmoCancelada() {
    CombinedScore score = score();
    score.setInvoiceRef("REF-123");
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.changeClient(10L, 2L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("nota fiscal");
    verify(combinedScoreRepository, never()).save(any());
  }

  @Test
  void bloqueiaQuandoBoletoCanceladoDeixouNossoNumero() {
    CombinedScore score = score();
    score.setOurNumberSicoob("999");
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.changeClient(10L, 2L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("boleto");
  }

  @Test
  void recusaMesmoCliente() {
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score()));

    assertThatThrownBy(() -> service.changeClient(10L, 1L, actor))
        .isInstanceOf(CombinedScoreException.class);
  }

  @Test
  void recusaClienteInexistente() {
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score()));
    when(clientRepository.findById(2L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.changeClient(10L, 2L, actor))
        .isInstanceOf(ClientException.class);
    verify(combinedScoreRepository, never()).save(any());
  }
}
