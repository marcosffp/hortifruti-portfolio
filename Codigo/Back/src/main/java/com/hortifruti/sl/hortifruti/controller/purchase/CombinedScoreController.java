package com.hortifruti.sl.hortifruti.controller.purchase;

import com.hortifruti.sl.hortifruti.dto.common.MessageResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.ChangeCombinedScoreClientRequest;
import com.hortifruti.sl.hortifruti.dto.purchase.ChangeCombinedScoreClientResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.CombinedScoreRequest;
import com.hortifruti.sl.hortifruti.dto.purchase.CombinedScoreResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.GroupedProductResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.PurchaseImageResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.RecalculateCombinedScoreResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.WildcardBilletRequest;
import com.hortifruti.sl.hortifruti.dto.purchase.client.ClientLastGroupingResponse;
import com.hortifruti.sl.hortifruti.model.User;
import com.hortifruti.sl.hortifruti.service.purchase.CombinedScoreCancellationService;
import com.hortifruti.sl.hortifruti.service.purchase.CombinedScoreClientChangeService;
import com.hortifruti.sl.hortifruti.service.purchase.CombinedScorePhotoService;
import com.hortifruti.sl.hortifruti.service.purchase.CombinedScoreRecalculationService;
import com.hortifruti.sl.hortifruti.service.purchase.CombinedScoreService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@AllArgsConstructor
@RequestMapping("/combined-scores")
@Tag(
    name = "CombinedScore Management",
    description = "Operações relacionadas ao gerenciamento de scores combinados")
public class CombinedScoreController {

  private final CombinedScoreService combinedScoreService;
  private final CombinedScoreCancellationService combinedScoreCancellationService;
  private final CombinedScorePhotoService combinedScorePhotoService;
  private final CombinedScoreClientChangeService combinedScoreClientChangeService;
  private final CombinedScoreRecalculationService combinedScoreRecalculationService;

  @PostMapping("/create")
  public ResponseEntity<MessageResponse> createCombinedScore(
      @Valid @RequestBody CombinedScoreRequest request) {
    combinedScoreService.createCombinedScore(request);
    return ResponseEntity.ok(new MessageResponse("Agrupamento criado com sucesso."));
  }

  /**
   * Cria um agrupamento avulso com o produto coringa (R$1/kg), para clientes configurados como
   * "somente boleto".
   */
  @PostMapping("/create-wildcard-billet")
  public ResponseEntity<Long> createWildcardBillet(
      @Valid @RequestBody WildcardBilletRequest request) {
    Long combinedScoreId = combinedScoreService.createWildcardCombinedScore(request);
    return ResponseEntity.ok(combinedScoreId);
  }

  @GetMapping
  public ResponseEntity<Page<CombinedScoreResponse>> listGroupings(
      @RequestParam(required = false) Long clientId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {

    Pageable pageable = PageRequest.of(page, size);
    Page<CombinedScoreResponse> response = combinedScoreService.listGroupings(clientId, pageable);
    return ResponseEntity.ok(response);
  }

  @GetMapping("/last-per-client")
  public ResponseEntity<List<ClientLastGroupingResponse>> getLastGroupingPerClient() {
    return ResponseEntity.ok(combinedScoreService.getLastGroupingPerClient());
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<MessageResponse> cancelGrouping(@PathVariable Long id) {
    combinedScoreCancellationService.cancelGrouping(id);
    return ResponseEntity.ok(new MessageResponse("Agrupamento cancelado com sucesso."));
  }

  /**
   * Transfere o agrupamento (e todas as compras vinculadas) para outro cliente. Recusado se o
   * agrupamento já tiver boleto ou NF gerados — ver {@link CombinedScoreClientChangeService}.
   */
  @PatchMapping("/{id}/client")
  public ResponseEntity<ChangeCombinedScoreClientResponse> changeClient(
      @PathVariable Long id,
      @Valid @RequestBody ChangeCombinedScoreClientRequest request,
      @AuthenticationPrincipal User user) {
    CombinedScoreClientChangeService.Result result =
        combinedScoreClientChangeService.changeClient(id, request.newClientId(), user);
    return ResponseEntity.ok(
        new ChangeCombinedScoreClientResponse(
            "Cliente do agrupamento alterado com sucesso.",
            result.transferredPurchases(),
            result.repricedItems(),
            result.purchasesWithoutPriceTable(),
            result.newTotal()));
  }

  /**
   * Refaz a busca das compras do período do agrupamento, ajusta os vínculos e recalcula produtos e
   * total. Recusado se o agrupamento já tiver boleto ou NF gerados — ver {@link
   * CombinedScoreRecalculationService}.
   */
  @PostMapping("/{id}/recalculate")
  public ResponseEntity<RecalculateCombinedScoreResponse> recalculate(
      @PathVariable Long id, @AuthenticationPrincipal User user) {
    CombinedScoreRecalculationService.Result result =
        combinedScoreRecalculationService.recalculate(id, user);
    return ResponseEntity.ok(
        new RecalculateCombinedScoreResponse(
            "Agrupamento recalculado com sucesso.",
            result.addedPurchaseIds().size(),
            result.removedPurchaseIds().size(),
            result.totalPurchases(),
            result.purchasesInOtherGroupings(),
            result.previousTotal(),
            result.newTotal()));
  }

  @PatchMapping("/confirm-payment/{id}")
  public ResponseEntity<MessageResponse> confirmPayment(@PathVariable Long id) {
    combinedScoreService.confirmPayment(id);
    return ResponseEntity.ok(new MessageResponse("Pagamento confirmado com sucesso."));
  }

  @PatchMapping("/cancel-payment/{id}")
  public ResponseEntity<MessageResponse> cancelPayment(@PathVariable Long id) {
    combinedScoreService.cancelPayment(id);
    return ResponseEntity.ok(new MessageResponse("Pagamento cancelado com sucesso."));
  }

  @GetMapping("/{id}/imagens")
  public ResponseEntity<List<PurchaseImageResponse>> listImages(@PathVariable Long id) {
    return ResponseEntity.ok(combinedScoreService.listImagesByCombinedScoreId(id));
  }

  /** Baixa o PDF com as fotos de comprovante das compras deste agrupamento, uma por página. */
  @GetMapping("/{id}/fotos/pdf")
  public ResponseEntity<byte[]> downloadPhotosPdf(@PathVariable Long id) {
    return combinedScorePhotoService.getStoredPhotosPdf(id);
  }

  @GetMapping("/{id}/grouped-products")
  public ResponseEntity<List<GroupedProductResponse>> getGroupedProductsByCombinedScoreId(
      @PathVariable Long id) {
    return ResponseEntity.ok(combinedScoreService.getGroupedProductsByCombinedScoreId(id));
  }
}
