package com.hortifruti.sl.hortifruti.service.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hortifruti.sl.hortifruti.exception.purchase.ClientException;
import com.hortifruti.sl.hortifruti.exception.purchase.PurchaseException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.InvoiceProduct;
import com.hortifruti.sl.hortifruti.model.purchase.Purchase;
import com.hortifruti.sl.hortifruti.model.purchase.PurchaseClientChangeLog;
import com.hortifruti.sl.hortifruti.repository.purchase.ClientRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.CombinedScoreRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseClientChangeLogRepository;
import com.hortifruti.sl.hortifruti.repository.purchase.PurchaseRepository;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.NotaPrecoOficialChecker;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.PurchaseRepricer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PurchaseClientChangeServiceTest {

  @Mock private PurchaseRepository purchaseRepository;
  @Mock private CombinedScoreRepository combinedScoreRepository;
  @Mock private ClientRepository clientRepository;
  @Mock private PurchaseClientChangeLogRepository changeLogRepository;
  @Mock private NotaPrecoOficialChecker notaPrecoOficialChecker;

  private PurchaseClientChangeService service;
  private User actor;
  private Client oldClient;

  @BeforeEach
  void setUp() {
    service =
        new PurchaseClientChangeService(
            purchaseRepository,
            combinedScoreRepository,
            clientRepository,
            changeLogRepository,
            new PurchaseRepricer(notaPrecoOficialChecker));
    actor = new User();
    actor.setId(7L);
    actor.setUsername("operador");
    oldClient = Client.builder().id(1L).build();
  }

  private Purchase purchase(Long combinedScoreId) {
    Purchase p =
        Purchase.builder()
            .id(100L)
            .client(oldClient)
            .combinedScoreId(combinedScoreId)
            .purchaseDate(LocalDateTime.of(2026, 3, 5, 0, 0))
            .total(new BigDecimal("50.00"))
            .invoiceProducts(new ArrayList<>())
            .build();
    p.setCreatedAt(LocalDateTime.of(2026, 3, 5, 10, 0));
    return p;
  }

  private InvoiceProduct item(Purchase purchase, String code, String price, String quantity) {
    InvoiceProduct item =
        InvoiceProduct.builder()
            .code(code)
            .price(new BigDecimal(price))
            .quantity(new BigDecimal(quantity))
            .purchase(purchase)
            .build();
    purchase.getInvoiceProducts().add(item);
    return item;
  }

  private CombinedScore score() {
    return CombinedScore.builder().id(10L).clientId(1L).totalValue(BigDecimal.TEN).build();
  }

  @Test
  void trocaClienteDeCompraAvulsaERegistraAuditoria() {
    Purchase purchase = purchase(null);
    Client newClient = Client.builder().id(2L).lastPurchaseDate(LocalDate.of(2026, 1, 1)).build();
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(purchaseRepository.save(purchase)).thenReturn(purchase);

    Purchase result = service.changeClient(100L, 2L, actor).purchase();

    assertThat(result.getClient()).isSameAs(newClient);
    assertThat(newClient.getLastPurchaseDate()).isEqualTo(LocalDate.of(2026, 3, 5));
    ArgumentCaptor<PurchaseClientChangeLog> log =
        ArgumentCaptor.forClass(PurchaseClientChangeLog.class);
    verify(changeLogRepository).save(log.capture());
    assertThat(log.getValue().getPurchaseId()).isEqualTo(100L);
    assertThat(log.getValue().getPreviousClientId()).isEqualTo(1L);
    assertThat(log.getValue().getNewClientId()).isEqualTo(2L);
    assertThat(log.getValue().getChangedByUsername()).isEqualTo("operador");
  }

  @Test
  void recalculaPrecosPelaTabelaDoNovoCliente() {
    Purchase purchase = purchase(null);
    InvoiceProduct tomate = item(purchase, "100", "5.00", "4");
    InvoiceProduct alface = item(purchase, "200", "3.00", "10");
    InvoiceProduct naoCotado = item(purchase, "300", "2.50", "2");
    Client newClient = Client.builder().id(2L).build();
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(notaPrecoOficialChecker.precosVigentesPorCodigoProduto(2L, LocalDate.of(2026, 3, 5)))
        .thenReturn(Map.of("100", new BigDecimal("6.50"), "200", new BigDecimal("3.00")));
    when(purchaseRepository.save(purchase)).thenReturn(purchase);

    PurchaseClientChangeService.Result result = service.changeClient(100L, 2L, actor);

    assertThat(tomate.getPrice()).isEqualByComparingTo("6.50");
    assertThat(alface.getPrice()).isEqualByComparingTo("3.00");
    assertThat(naoCotado.getPrice()).isEqualByComparingTo("2.50");
    // 4 * 6.50 + 10 * 3.00 + 2 * 2.50
    assertThat(purchase.getTotal()).isEqualByComparingTo("61.00");
    assertThat(result.repricedItems()).isEqualTo(1);
    assertThat(result.newClientHasPriceTable()).isTrue();

    ArgumentCaptor<PurchaseClientChangeLog> log =
        ArgumentCaptor.forClass(PurchaseClientChangeLog.class);
    verify(changeLogRepository).save(log.capture());
    assertThat(log.getValue().getRepricedItems()).isEqualTo(1);
    assertThat(log.getValue().getPreviousTotal()).isEqualByComparingTo("50.00");
    assertThat(log.getValue().getNewTotal()).isEqualByComparingTo("61.00");
  }

  @Test
  void semTabelaVigenteMantemPrecosETotal() {
    Purchase purchase = purchase(null);
    InvoiceProduct tomate = item(purchase, "100", "5.00", "10");
    Client newClient = Client.builder().id(2L).build();
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(notaPrecoOficialChecker.precosVigentesPorCodigoProduto(2L, LocalDate.of(2026, 3, 5)))
        .thenReturn(Map.of());
    when(purchaseRepository.save(purchase)).thenReturn(purchase);

    PurchaseClientChangeService.Result result = service.changeClient(100L, 2L, actor);

    assertThat(tomate.getPrice()).isEqualByComparingTo("5.00");
    assertThat(purchase.getTotal()).isEqualByComparingTo("50.00");
    assertThat(result.repricedItems()).isZero();
    assertThat(result.newClientHasPriceTable()).isFalse();
  }

  @Test
  void naoRetrocedeUltimaCompraDoNovoCliente() {
    Purchase purchase = purchase(null);
    Client newClient = Client.builder().id(2L).lastPurchaseDate(LocalDate.of(2026, 6, 1)).build();
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase));
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(purchaseRepository.save(purchase)).thenReturn(purchase);

    service.changeClient(100L, 2L, actor);

    assertThat(newClient.getLastPurchaseDate()).isEqualTo(LocalDate.of(2026, 6, 1));
    verify(clientRepository, never()).save(any());
  }

  @Test
  void recusaCompraVinculadaAAgrupamentoComBoleto() {
    CombinedScore score = score();
    score.setHasBillet(true);
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase(10L)));
    when(combinedScoreRepository.findById(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.changeClient(100L, 2L, actor))
        .isInstanceOf(PurchaseException.class)
        .hasMessageContaining("boleto gerado");
    verify(purchaseRepository, never()).save(any());
    verify(changeLogRepository, never()).save(any());
  }

  @Test
  void recusaCompraVinculadaAAgrupamentoComNotaCancelada() {
    CombinedScore score = score();
    score.setInvoiceRef("ref-123");
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase(10L)));
    when(combinedScoreRepository.findById(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.changeClient(100L, 2L, actor))
        .isInstanceOf(PurchaseException.class)
        .hasMessageContaining("nota fiscal gerada");
  }

  @Test
  void compraVinculadaSemDocumentosDeveUsarEdicaoDoAgrupamento() {
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase(10L)));
    when(combinedScoreRepository.findById(10L)).thenReturn(Optional.of(score()));

    assertThatThrownBy(() -> service.changeClient(100L, 2L, actor))
        .isInstanceOf(PurchaseException.class)
        .hasMessageContaining("Editar agrupamento");
    verify(purchaseRepository, never()).save(any());
  }

  @Test
  void vinculoOrfaoETratadoComoCompraAvulsa() {
    Purchase purchase = purchase(99L);
    Client newClient = Client.builder().id(2L).build();
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase));
    when(combinedScoreRepository.findById(99L)).thenReturn(Optional.empty());
    when(clientRepository.findById(2L)).thenReturn(Optional.of(newClient));
    when(purchaseRepository.save(purchase)).thenReturn(purchase);

    service.changeClient(100L, 2L, actor);

    assertThat(purchase.getClient()).isSameAs(newClient);
  }

  @Test
  void recusaMesmoCliente() {
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase(null)));

    assertThatThrownBy(() -> service.changeClient(100L, 1L, actor))
        .isInstanceOf(PurchaseException.class)
        .hasMessageContaining("já pertence");
  }

  @Test
  void recusaClienteInexistente() {
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(purchase(null)));
    when(clientRepository.findById(2L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.changeClient(100L, 2L, actor))
        .isInstanceOf(ClientException.class);
    verify(purchaseRepository, never()).save(any());
  }

  @Test
  void recusaCompraInexistente() {
    when(purchaseRepository.findByIdForUpdate(100L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.changeClient(100L, 2L, actor))
        .isInstanceOf(PurchaseException.class);
  }
}
