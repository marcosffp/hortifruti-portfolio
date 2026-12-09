package com.hortifruti.sl.hortifruti.service.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hortifruti.sl.hortifruti.exception.purchase.CombinedScoreException;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.model.purchase.Client;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScore;
import com.hortifruti.sl.hortifruti.model.purchase.CombinedScoreRecalculationLog;
import com.hortifruti.sl.hortifruti.model.purchase.GroupedProduct;
import com.hortifruti.sl.hortifruti.model.purchase.InvoiceProduct;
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
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CombinedScoreRecalculationServiceTest {

  private static final LocalDateTime START = LocalDateTime.of(2026, 12, 1, 0, 0, 0);
  private static final LocalDateTime END = LocalDateTime.of(2026, 12, 9, 23, 59, 59);

  @Mock private CombinedScoreRepository combinedScoreRepository;
  @Mock private ClientRepository clientRepository;
  @Mock private PurchaseRepository purchaseRepository;
  @Mock private CombinedScoreRecalculationLogRepository recalculationLogRepository;
  @Mock private CombinedScorePhotoService combinedScorePhotoService;

  private CombinedScoreRecalculationService service;
  private User actor;
  private Client client;

  @BeforeEach
  void setUp() {
    service =
        new CombinedScoreRecalculationService(
            combinedScoreRepository,
            clientRepository,
            purchaseRepository,
            recalculationLogRepository,
            new GroupedProductService(),
            combinedScorePhotoService);
    actor = new User();
    actor.setId(7L);
    actor.setUsername("operador");
    client = Client.builder().id(1L).variablePrice(false).build();
  }

  private CombinedScore score() {
    return CombinedScore.builder()
        .id(10L)
        .clientId(1L)
        .status(Status.PENDENTE)
        .totalValue(new BigDecimal("20.00"))
        .periodStart(START)
        .periodEnd(END)
        .groupedProducts(new ArrayList<>())
        .build();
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

  private Purchase purchase(
      long id, Client owner, LocalDateTime date, Long combinedScoreId, InvoiceProduct... items) {
    Purchase purchase =
        Purchase.builder()
            .id(id)
            .client(owner)
            .purchaseDate(date)
            .combinedScoreId(combinedScoreId)
            .invoiceProducts(new ArrayList<>(List.of(items)))
            .build();
    for (InvoiceProduct item : items) {
      item.setPurchase(purchase);
    }
    return purchase;
  }

  private void stubScoreAndClient(CombinedScore score) {
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));
    when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
  }

  @Test
  void incluiCompraNovaDoPeriodoERecalculaTudo() {
    CombinedScore score = score();
    Purchase existing = purchase(100L, client, START.plusDays(1), 10L, item("A", "5.00", "4"));
    // Cadastrada depois da criação do agrupamento, exatamente nos limites do período.
    Purchase onStart = purchase(101L, client, START, null, item("A", "5.00", "2"));
    Purchase onEnd = purchase(102L, client, END, null, item("B", "3.00", "10"));
    stubScoreAndClient(score);
    when(purchaseRepository.findRecalculationCandidatesForUpdate(10L, 1L, START, END))
        .thenReturn(List.of(existing, onStart, onEnd));

    CombinedScoreRecalculationService.Result result = service.recalculate(10L, actor);

    assertThat(result.addedPurchaseIds()).containsExactly(101L, 102L);
    assertThat(result.removedPurchaseIds()).isEmpty();
    assertThat(result.totalPurchases()).isEqualTo(3);
    assertThat(result.previousTotal()).isEqualByComparingTo("20.00");
    // A: 5,00 x 6 = 30; B: 3,00 x 10 = 30
    assertThat(result.newTotal()).isEqualByComparingTo("60.00");
    assertThat(onStart.getCombinedScoreId()).isEqualTo(10L);
    assertThat(onEnd.getCombinedScoreId()).isEqualTo(10L);
    assertThat(score.getGroupedProducts()).hasSize(2);
    assertThat(score.getGroupedProducts())
        .allSatisfy(product -> assertThat(product.getCombinedScore()).isSameAs(score));
    assertThat(
            score.getGroupedProducts().stream()
                .filter(p -> p.getCode().equals("A"))
                .map(GroupedProduct::getQuantity)
                .findFirst())
        .hasValueSatisfying(q -> assertThat(q).isEqualByComparingTo("6"));

    verify(combinedScorePhotoService).regeneratePhotosPdf(10L);
    ArgumentCaptor<CombinedScoreRecalculationLog> log =
        ArgumentCaptor.forClass(CombinedScoreRecalculationLog.class);
    verify(recalculationLogRepository).save(log.capture());
    assertThat(log.getValue().getAddedPurchaseIds()).isEqualTo("101,102");
    assertThat(log.getValue().getRemovedPurchaseIds()).isEmpty();
    assertThat(log.getValue().getTotalPurchases()).isEqualTo(3);
    assertThat(log.getValue().getNewTotal()).isEqualByComparingTo("60.00");
    assertThat(log.getValue().getRecalculatedByUsername()).isEqualTo("operador");
  }

  @Test
  void desvinculaCompraQueNaoAtendeMaisSemExcluirNemMexerNaFoto() {
    CombinedScore score = score();
    Client other = Client.builder().id(2L).build();
    Purchase kept = purchase(100L, client, START.plusDays(1), 10L, item("A", "5.00", "4"));
    Purchase outOfPeriod = purchase(101L, client, END.plusSeconds(1), 10L, item("A", "5.00", "2"));
    outOfPeriod.setImagemR2Key("notas/101.jpg");
    Purchase otherClient = purchase(102L, other, START.plusDays(2), 10L, item("B", "1.00", "1"));
    stubScoreAndClient(score);
    when(purchaseRepository.findRecalculationCandidatesForUpdate(10L, 1L, START, END))
        .thenReturn(List.of(kept, outOfPeriod, otherClient));

    CombinedScoreRecalculationService.Result result = service.recalculate(10L, actor);

    assertThat(result.removedPurchaseIds()).containsExactly(101L, 102L);
    assertThat(result.addedPurchaseIds()).isEmpty();
    assertThat(result.newTotal()).isEqualByComparingTo("20.00");
    assertThat(outOfPeriod.getCombinedScoreId()).isNull();
    assertThat(outOfPeriod.getImagemR2Key()).isEqualTo("notas/101.jpg");
    assertThat(otherClient.getCombinedScoreId()).isNull();
    verify(purchaseRepository, never()).delete(any());
    verify(purchaseRepository, never()).deleteAll(any());
    verify(combinedScorePhotoService).regeneratePhotosPdf(10L);
  }

  @Test
  void naoIncluiCompraDeOutroAgrupamentoMasAceitaVinculoOrfao() {
    CombinedScore score = score();
    Purchase kept = purchase(100L, client, START.plusDays(1), 10L, item("A", "5.00", "4"));
    Purchase inOther = purchase(101L, client, START.plusDays(2), 20L, item("A", "5.00", "2"));
    Purchase orphan = purchase(102L, client, START.plusDays(3), 99L, item("A", "5.00", "1"));
    stubScoreAndClient(score);
    when(purchaseRepository.findRecalculationCandidatesForUpdate(10L, 1L, START, END))
        .thenReturn(List.of(kept, inOther, orphan));
    when(combinedScoreRepository.findAllById(any()))
        .thenReturn(List.of(CombinedScore.builder().id(20L).build()));

    CombinedScoreRecalculationService.Result result = service.recalculate(10L, actor);

    assertThat(result.addedPurchaseIds()).containsExactly(102L);
    assertThat(result.purchasesInOtherGroupings()).isEqualTo(1);
    assertThat(inOther.getCombinedScoreId()).isEqualTo(20L);
    assertThat(orphan.getCombinedScoreId()).isEqualTo(10L);
    assertThat(result.newTotal()).isEqualByComparingTo("25.00");
  }

  @Test
  void semMudancaNaComposicaoRecalculaValoresMasNaoRefazPdf() {
    CombinedScore score = score();
    Purchase kept = purchase(100L, client, START.plusDays(1), 10L, item("A", "5.00", "3"));
    stubScoreAndClient(score);
    when(purchaseRepository.findRecalculationCandidatesForUpdate(10L, 1L, START, END))
        .thenReturn(List.of(kept));

    CombinedScoreRecalculationService.Result result = service.recalculate(10L, actor);

    assertThat(result.addedPurchaseIds()).isEmpty();
    assertThat(result.removedPurchaseIds()).isEmpty();
    assertThat(result.newTotal()).isEqualByComparingTo("15.00");
    assertThat(score.getTotalValue()).isEqualByComparingTo("15.00");
    verify(purchaseRepository, never()).saveAll(any());
    verify(combinedScorePhotoService, never()).regeneratePhotosPdf(anyLong());
    verify(recalculationLogRepository).save(any());
  }

  @Test
  void bloqueiaQuandoHaBoleto() {
    CombinedScore score = score();
    score.setHasBillet(true);
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.recalculate(10L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("boleto gerado");
    verifyNoInteractions(purchaseRepository, recalculationLogRepository, combinedScorePhotoService);
  }

  @Test
  void bloqueiaQuandoHaNotaFiscalMesmoCancelada() {
    CombinedScore score = score();
    score.setInvoiceRef("REF-123");
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.recalculate(10L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("nota fiscal gerada");
    verifyNoInteractions(purchaseRepository, recalculationLogRepository, combinedScorePhotoService);
  }

  @Test
  void bloqueiaAgrupamentoNaoPendente() {
    CombinedScore score = score();
    score.setStatus(Status.PAGO);
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.recalculate(10L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("pendentes");
    verifyNoInteractions(purchaseRepository);
  }

  @Test
  void bloqueiaAgrupamentoSemPeriodoRegistrado() {
    CombinedScore score = score();
    score.setPeriodStart(null);
    score.setPeriodEnd(null);
    when(combinedScoreRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(score));

    assertThatThrownBy(() -> service.recalculate(10L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("período");
    verifyNoInteractions(purchaseRepository);
  }

  @Test
  void bloqueiaQuandoNenhumaCompraFicaria() {
    CombinedScore score = score();
    Purchase outOfPeriod = purchase(100L, client, START.minusDays(1), 10L, item("A", "5.00", "4"));
    stubScoreAndClient(score);
    when(purchaseRepository.findRecalculationCandidatesForUpdate(10L, 1L, START, END))
        .thenReturn(List.of(outOfPeriod));

    assertThatThrownBy(() -> service.recalculate(10L, actor))
        .isInstanceOf(CombinedScoreException.class)
        .hasMessageContaining("nenhuma compra");
    assertThat(outOfPeriod.getCombinedScoreId()).isEqualTo(10L);
    verify(purchaseRepository, never()).saveAll(any());
    verify(recalculationLogRepository, never()).save(any());
  }
}
