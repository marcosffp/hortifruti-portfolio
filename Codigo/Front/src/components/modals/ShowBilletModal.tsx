"use client";

import { Download, Printer, X } from "lucide-react";
import { useEffect, useState } from "react";
import { useBillet } from "@/hooks/useBillet";
import { showError, showSuccess } from "@/utils/toastUtils";

interface ShowBilletModalProps {
  isOpen: boolean;
  onClose: () => void;
  billetData: Blob;
  scoreNumber?: string | number | null;
  clientNumber?: string | null;
  clientName?: string | null;
  useStandardFileName?: boolean;
}

export default function ShowBilletModal({
  isOpen,
  onClose,
  billetData,
  scoreNumber,
  clientNumber,
  clientName,
  useStandardFileName,
}: ShowBilletModalProps) {
  const [pdfUrl, setPdfUrl] = useState<string>("");
  const { downloadBillet } = useBillet();

  useEffect(() => {
    if (billetData && isOpen) {
      const url = URL.createObjectURL(billetData);
      setPdfUrl(url);

      return () => {
        URL.revokeObjectURL(url);
      };
    }
  }, [billetData, isOpen]);

  const handleDownload = () => {
    downloadBillet(billetData, Number(scoreNumber), clientNumber || "unknown", {
      clientName,
      useStandardFileName,
    })
      .then(() => {
        showSuccess("Boleto baixado com sucesso");
      })
      .catch((error) => {
        showError("Erro ao baixar o boleto");
        console.error(error);
      });
  };

  const handlePrint = () => {
    try {
      const printWindow = window.open(pdfUrl, "_blank");
      if (printWindow) {
        printWindow.onload = () => {
          printWindow.print();
        };
      }
    } catch (error) {
      showError("Erro ao imprimir o boleto");
      console.error(error);
    }
  };

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 bg-black/50 flex items-center justify-center z-50 p-4">
      <div className="bg-white rounded-lg shadow-xl w-full max-w-5xl max-h-[90dvh] overflow-hidden flex flex-col">
        <div className="flex justify-between items-center p-6 border-b border-gray-300">
          <h2 className="text-xl font-semibold">
            Boleto - Agrupamento {scoreNumber || ""}
          </h2>
          <button
            type="button"
            onClick={onClose}
            className="p-2 hover:bg-gray-100 rounded-lg transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="flex-1 overflow-auto p-6">
          {pdfUrl ? (
            <iframe
              src={pdfUrl}
              className="w-full h-full min-h-[600px] border border-gray-300 rounded"
              title="Boleto PDF"
            />
          ) : (
            <div className="flex items-center justify-center h-full">
              <p className="text-gray-500">Carregando boleto...</p>
            </div>
          )}
        </div>

        <div className="flex justify-end gap-3 p-6 border-t border-gray-300">
          <button
            type="button"
            onClick={handlePrint}
            className="flex items-center gap-2 px-4 py-2 bg-blue-800 text-white rounded-lg hover:bg-blue-900 transition-colors"
          >
            <Printer className="w-4 h-4" />
            Imprimir
          </button>
          <button
            type="button"
            onClick={handleDownload}
            className="flex items-center gap-2 px-4 py-2 bg-green-600 text-white rounded-lg hover:bg-green-700 transition-colors"
          >
            <Download className="w-4 h-4" />
            Baixar PDF
          </button>
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 bg-gray-200 text-gray-700 rounded-lg hover:bg-gray-300 transition-colors"
          >
            Fechar
          </button>
        </div>
      </div>
    </div>
  );
}
