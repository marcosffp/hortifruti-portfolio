"use client";

import { AlertTriangle, Info } from "lucide-react";
import { useEffect, useState } from "react";
import { toast } from "react-toastify";
import ClientAutocompleteField from "@/components/ui/ClientAutocompleteField";
import { useClient } from "@/hooks/useClient";
import { usePurchase } from "@/hooks/usePurchase";
import type { ClientSelectionInfo } from "@/types/clientType";
import type { ChangePurchaseClientResult } from "@/types/purchaseType";

interface PurchaseClientFieldProps {
  purchaseId: number;
  clientId: number;
  /** Agrupamento ao qual a compra está vinculada, ou null para compra avulsa. */
  combinedScoreId: number | null;
  onChanged: () => void;
}

function describeRepricing(result: ChangePurchaseClientResult): string {
  if (!result.newClientHasPriceTable)
    return "O novo cliente não tem tabela de preços vigente na data da compra — preços mantidos.";
  if (result.repricedItems === 0)
    return "Preços já conferem com a tabela do novo cliente.";
  const total = result.purchase.total.toLocaleString("pt-BR", {
    style: "currency",
    currency: "BRL",
  });
  return `${result.repricedItems} ${result.repricedItems === 1 ? "item teve o preço ajustado" : "itens tiveram o preço ajustado"} pela tabela do novo cliente. Novo total: ${total}.`;
}

/**
 * Cliente da compra, com a opção de trocá-lo quando a compra não está em nenhum agrupamento. Compra
 * agrupada só troca de cliente pelo "Editar agrupamento" (que leva todas as compras juntas e
 * bloqueia se já houver boleto/NF). Quem decide de fato é o backend (PurchaseClientChangeService) —
 * esta checagem só evita oferecer uma ação que já se sabe que vai ser recusada.
 */
export default function PurchaseClientField({
  purchaseId,
  clientId,
  combinedScoreId,
  onChanged,
}: PurchaseClientFieldProps) {
  const { getAllClientsForSelection } = useClient();
  const { changePurchaseClient } = usePurchase();

  const [clients, setClients] = useState<ClientSelectionInfo[]>([]);
  const [editing, setEditing] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [newClientId, setNewClientId] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    getAllClientsForSelection()
      .then(setClients)
      .catch(() => toast.error("Erro ao carregar clientes"));
  }, [getAllClientsForSelection]);

  const currentClientName =
    clients.find((c) => c.clientId === clientId)?.clientName ?? "—";
  const newClientName =
    clients.find((c) => c.clientId === newClientId)?.clientName ?? null;
  const otherClients = clients.filter((c) => c.clientId !== clientId);
  const isGrouped = combinedScoreId != null;

  const reset = () => {
    setEditing(false);
    setConfirming(false);
    setNewClientId(null);
  };

  const handleConfirm = async () => {
    if (!newClientId || saving) return;
    setSaving(true);
    try {
      const result = await changePurchaseClient(purchaseId, newClientId);
      toast.success(
        `Compra #${purchaseId} transferida para ${newClientName ?? "o novo cliente"}. ${describeRepricing(result)}`,
      );
      reset();
      onChanged();
    } catch (error) {
      toast.error(
        error instanceof Error
          ? error.message
          : "Erro ao alterar o cliente da compra",
      );
      setConfirming(false);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="mb-4">
      <div className="flex flex-wrap items-end gap-2">
        <div>
          <span className="block text-sm font-medium text-gray-700 mb-1">
            Cliente
          </span>
          <span className="block p-2 text-sm">{currentClientName}</span>
        </div>
        {!isGrouped && !editing && (
          <button
            type="button"
            onClick={() => setEditing(true)}
            className="px-3 py-2 text-sm font-medium bg-white text-green-700 border border-green-600 rounded-lg hover:bg-green-50 transition-colors"
          >
            Alterar cliente
          </button>
        )}
      </div>

      {isGrouped && (
        <div className="mt-2 flex gap-2 rounded-lg border border-blue-200 bg-blue-50 p-3 text-sm text-blue-900">
          <Info className="w-4 h-4 mt-0.5 shrink-0" />
          <p>
            Esta compra está vinculada ao agrupamento #{combinedScoreId}. Para
            trocar o cliente, use "Editar agrupamento", que transfere todas as
            compras vinculadas juntas — desde que o agrupamento não tenha boleto
            nem nota fiscal gerados.
          </p>
        </div>
      )}

      {!isGrouped && editing && (
        <div className="mt-2 rounded-lg border border-gray-200 p-3">
          {confirming ? (
            <div className="flex gap-2 rounded-lg border border-red-300 bg-red-50 p-3 text-sm text-red-900">
              <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
              <p>
                Confirma transferir a compra #{purchaseId} de{" "}
                <strong>{currentClientName}</strong> para{" "}
                <strong>{newClientName}</strong>? Ela deixará de aparecer nas
                compras do cliente atual, e os preços dos itens serão
                recalculados pela tabela de preços do novo cliente vigente na
                data da compra (itens não cotados mantêm o preço).
              </p>
            </div>
          ) : (
            <div className="max-w-md">
              <span className="block text-sm font-medium mb-1">
                Novo cliente
              </span>
              <ClientAutocompleteField
                clients={otherClients}
                value={newClientId}
                onSelect={(id) => setNewClientId(id)}
              />
            </div>
          )}
          <div className="flex justify-end gap-2 mt-3">
            <button
              type="button"
              className="px-3 py-2 text-sm rounded-lg bg-gray-100 hover:bg-gray-200"
              onClick={confirming ? () => setConfirming(false) : reset}
              disabled={saving}
            >
              {confirming ? "Voltar" : "Cancelar"}
            </button>
            {confirming ? (
              <button
                type="button"
                disabled={saving}
                className="px-3 py-2 text-sm font-medium rounded-lg bg-red-600 text-white hover:bg-red-700 disabled:opacity-50"
                onClick={handleConfirm}
              >
                {saving ? "Transferindo..." : "Confirmar transferência"}
              </button>
            ) : (
              <button
                type="button"
                disabled={!newClientId}
                className="px-3 py-2 text-sm font-medium rounded-lg bg-green-600 text-white hover:bg-green-700 disabled:opacity-50"
                onClick={() => setConfirming(true)}
              >
                Continuar
              </button>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
