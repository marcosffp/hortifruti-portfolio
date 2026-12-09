"use client";

import { AlertTriangle, RefreshCw, X } from "lucide-react";
import { useEffect, useState } from "react";
import ClientAutocompleteField from "@/components/ui/ClientAutocompleteField";
import { useClient } from "@/hooks/useClient";
import { useCombinedScore } from "@/hooks/useCombinedScore";
import type { ClientSelectionInfo } from "@/types/clientType";
import type {
  ChangeGroupingClientResult,
  CombinedScoreType,
  RecalculateGroupingResult,
} from "@/types/combinedScoreType";
import { showError, showSuccess } from "@/utils/toastUtils";

interface EditGroupingModalProps {
  score: CombinedScoreType;
  currentClientName: string | null;
  onClose: () => void;
  onChanged: () => void;
}

/**
 * Motivo pelo qual o cliente não pode ser trocado, ou null se pode. Espelha a regra do backend
 * (CombinedScoreClientChangeService), que é quem decide de fato — esta checagem só evita abrir o
 * fluxo quando já se sabe que vai ser recusado.
 */
function getBlockReason(score: CombinedScoreType): string | null {
  const hasBillet = score.hasBillet;
  const hasInvoice = score.hasInvoice || !!score.invoiceRef;
  if (hasBillet && hasInvoice)
    return "Este agrupamento já possui boleto e nota fiscal gerados.";
  if (hasBillet) return "Este agrupamento já possui boleto gerado.";
  if (hasInvoice) return "Este agrupamento já possui nota fiscal gerada.";
  return null;
}

/**
 * Motivo pelo qual o agrupamento não pode ser recalculado além de boleto/NF (já cobertos por
 * getBlockReason), ou null se pode. Espelha CombinedScoreRecalculationService — o backend refaz
 * todas as checagens no momento da execução.
 */
function getRecalculateBlockReason(score: CombinedScoreType): string | null {
  if (score.status !== "PENDENTE")
    return "Só agrupamentos pendentes podem ser recalculados.";
  if (!score.periodStart || !score.periodEnd)
    return "Este agrupamento não tem período de compras registrado (foi criado antes desse registro existir ou é um boleto avulso), então não pode ser recalculado.";
  return null;
}

function formatPeriodDate(value: string): string {
  const [date] = value.split("T");
  const [year, month, day] = date.split("-");
  return `${day}/${month}/${year}`;
}

function formatCurrency(value: number): string {
  return value.toLocaleString("pt-BR", { style: "currency", currency: "BRL" });
}

function describeRecalculation(result: RecalculateGroupingResult): string {
  const parts: string[] = [];
  if (result.addedPurchases === 0 && result.removedPurchases === 0) {
    parts.push("Nenhuma compra entrou ou saiu.");
  } else {
    if (result.addedPurchases > 0)
      parts.push(
        `${result.addedPurchases} ${result.addedPurchases === 1 ? "compra incluída" : "compras incluídas"}.`,
      );
    if (result.removedPurchases > 0)
      parts.push(
        `${result.removedPurchases} ${result.removedPurchases === 1 ? "compra desvinculada" : "compras desvinculadas"}.`,
      );
  }
  if (result.purchasesInOtherGroupings > 0)
    parts.push(
      `${result.purchasesInOtherGroupings} ${result.purchasesInOtherGroupings === 1 ? "compra do período já pertence" : "compras do período já pertencem"} a outro agrupamento e não ${result.purchasesInOtherGroupings === 1 ? "foi incluída" : "foram incluídas"}.`,
    );
  parts.push(
    `Total: ${formatCurrency(result.previousTotal)} → ${formatCurrency(result.newTotal)} (${result.totalPurchases} ${result.totalPurchases === 1 ? "compra" : "compras"}).`,
  );
  return parts.join(" ");
}

function describeRepricing(result: ChangeGroupingClientResult): string {
  const total = result.newTotal.toLocaleString("pt-BR", {
    style: "currency",
    currency: "BRL",
  });
  const parts: string[] = [];
  if (result.repricedItems > 0) {
    parts.push(
      `${result.repricedItems} ${result.repricedItems === 1 ? "item teve o preço ajustado" : "itens tiveram o preço ajustado"} pela tabela do novo cliente. Novo total: ${total}.`,
    );
  } else if (result.transferredPurchases > 0) {
    parts.push("Nenhum preço precisou ser ajustado.");
  }
  if (result.purchasesWithoutPriceTable > 0) {
    parts.push(
      `${result.purchasesWithoutPriceTable} ${result.purchasesWithoutPriceTable === 1 ? "compra não tem" : "compras não têm"} tabela de preços vigente do novo cliente — preços mantidos.`,
    );
  }
  return parts.join(" ");
}

export default function EditGroupingModal({
  score,
  currentClientName,
  onClose,
  onChanged,
}: EditGroupingModalProps) {
  const { getAllClientsForSelection } = useClient();
  const { changeGroupingClient, recalculateGrouping } = useCombinedScore();

  const [clients, setClients] = useState<ClientSelectionInfo[]>([]);
  const [newClientId, setNewClientId] = useState<number | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [saving, setSaving] = useState(false);
  const [confirmingRecalc, setConfirmingRecalc] = useState(false);
  const [recalculating, setRecalculating] = useState(false);

  const blockReason = getBlockReason(score);
  const recalcBlockReason = getRecalculateBlockReason(score);
  const busy = saving || recalculating;
  const scoreLabel = score.number || score.id;

  useEffect(() => {
    if (blockReason) return;
    getAllClientsForSelection()
      .then((all) =>
        setClients(all.filter((c) => c.clientId !== score.clientId)),
      )
      .catch(() => showError("Erro ao carregar clientes"));
  }, [blockReason, getAllClientsForSelection, score.clientId]);

  const newClientName =
    clients.find((c) => c.clientId === newClientId)?.clientName ?? null;

  const handleConfirm = async () => {
    if (!newClientId || saving) return;
    setSaving(true);
    try {
      const result = await changeGroupingClient(score.id, newClientId);
      showSuccess(
        `Agrupamento ${scoreLabel} transferido para ${newClientName ?? "o novo cliente"}. ${describeRepricing(result)}`,
      );
      onChanged();
      onClose();
    } catch (error) {
      showError(
        error instanceof Error
          ? error.message
          : "Erro ao alterar o cliente do agrupamento",
      );
      setConfirming(false);
    } finally {
      setSaving(false);
    }
  };

  const handleRecalculate = async () => {
    if (busy) return;
    setRecalculating(true);
    try {
      const result = await recalculateGrouping(score.id);
      showSuccess(
        `Agrupamento ${scoreLabel} recalculado. ${describeRecalculation(result)}`,
      );
      onChanged();
      onClose();
    } catch (error) {
      showError(
        error instanceof Error
          ? error.message
          : "Erro ao recalcular o agrupamento",
      );
      setConfirmingRecalc(false);
    } finally {
      setRecalculating(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 px-4">
      <div className="bg-white rounded-lg shadow-lg p-6 w-full max-w-md">
        <div className="flex items-start justify-between mb-4">
          <h2 className="text-lg font-semibold">
            Editar agrupamento {scoreLabel}
          </h2>
          <button
            type="button"
            onClick={onClose}
            className="text-gray-500 hover:text-gray-700 cursor-pointer"
            aria-label="Fechar"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="mb-4 text-sm">
          <span className="text-gray-600">Cliente atual: </span>
          <span className="font-medium">{currentClientName ?? "—"}</span>
        </div>

        {blockReason ? (
          <div className="flex gap-2 rounded-lg border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900">
            <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
            <p>
              {blockReason} Não é possível alterar o cliente nem recalcular o
              agrupamento depois que boleto ou nota fiscal foram emitidos, pois
              esses documentos já contêm os dados e o valor atuais.
            </p>
          </div>
        ) : confirmingRecalc ? (
          <div className="flex gap-2 rounded-lg border border-red-300 bg-red-50 p-3 text-sm text-red-900">
            <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
            <p>
              Confirma recalcular o agrupamento {scoreLabel}? As compras do
              período serão buscadas novamente: compras novas serão incluídas e
              as que não atendem mais aos critérios serão desvinculadas (sem
              serem excluídas — notinhas e fotos são mantidas). Os produtos
              agrupados e o valor total serão recalculados a partir de todas as
              compras vinculadas.
            </p>
          </div>
        ) : confirming ? (
          <div className="flex gap-2 rounded-lg border border-red-300 bg-red-50 p-3 text-sm text-red-900">
            <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
            <p>
              Confirma transferir o agrupamento {scoreLabel} de{" "}
              <strong>{currentClientName ?? "cliente atual"}</strong> para{" "}
              <strong>{newClientName}</strong>? Todas as compras vinculadas a
              este agrupamento também passarão para o novo cliente, e os preços
              dos itens serão recalculados pela tabela de preços do novo cliente
              vigente na data de cada compra (itens não cotados mantêm o preço).
              O valor total do agrupamento será atualizado.
            </p>
          </div>
        ) : (
          <div>
            <span className="block text-sm font-medium mb-1">Novo cliente</span>
            <ClientAutocompleteField
              clients={clients}
              value={newClientId}
              onSelect={(id) => setNewClientId(id)}
            />
            <p className="mt-2 text-xs text-gray-500">
              As compras deste agrupamento serão transferidas junto para o novo
              cliente, com os preços recalculados pela tabela dele.
            </p>

            <div className="mt-5 border-t pt-4">
              <span className="block text-sm font-medium mb-1">
                Recalcular agrupamento
              </span>
              {recalcBlockReason ? (
                <p className="text-xs text-gray-500">{recalcBlockReason}</p>
              ) : (
                <>
                  <p className="text-xs text-gray-500 mb-2">
                    Busca de novo as compras do período{" "}
                    <strong>
                      {formatPeriodDate(score.periodStart as string)} a{" "}
                      {formatPeriodDate(score.periodEnd as string)}
                    </strong>{" "}
                    (datas inclusas), inclui as que foram cadastradas depois,
                    desvincula as que não se enquadram mais e recalcula todos os
                    valores.
                  </p>
                  <button
                    type="button"
                    disabled={busy}
                    className="inline-flex items-center gap-2 px-3 py-1.5 rounded border border-green-600 text-green-700 hover:bg-green-50 cursor-pointer text-sm disabled:opacity-50 disabled:cursor-not-allowed"
                    onClick={() => setConfirmingRecalc(true)}
                  >
                    <RefreshCw className="w-4 h-4" />
                    Recalcular
                  </button>
                </>
              )}
            </div>
          </div>
        )}

        <div className="flex justify-end gap-2 mt-6">
          <button
            type="button"
            className="px-4 py-2 rounded bg-gray-100 hover:bg-gray-200 cursor-pointer"
            onClick={
              confirmingRecalc
                ? () => setConfirmingRecalc(false)
                : confirming
                  ? () => setConfirming(false)
                  : onClose
            }
            disabled={busy}
          >
            {confirming || confirmingRecalc
              ? "Voltar"
              : blockReason
                ? "Fechar"
                : "Cancelar"}
          </button>
          {!blockReason &&
            (confirmingRecalc ? (
              <button
                type="button"
                disabled={busy}
                className="px-4 py-2 rounded bg-red-600 text-white hover:bg-red-700 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                onClick={handleRecalculate}
              >
                {recalculating ? "Recalculando..." : "Confirmar recálculo"}
              </button>
            ) : confirming ? (
              <button
                type="button"
                disabled={saving}
                className="px-4 py-2 rounded bg-red-600 text-white hover:bg-red-700 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                onClick={handleConfirm}
              >
                {saving ? "Transferindo..." : "Confirmar transferência"}
              </button>
            ) : (
              <button
                type="button"
                disabled={!newClientId}
                className="px-4 py-2 rounded bg-green-600 text-white hover:bg-green-700 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                onClick={() => setConfirming(true)}
              >
                Alterar cliente
              </button>
            ))}
        </div>
      </div>
    </div>
  );
}
