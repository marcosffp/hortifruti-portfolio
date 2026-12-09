export interface CombinedScoreType {
  id: number;
  clientId: number;
  totalValue: number;
  dueDate: string | null;
  confirmedAt: string;
  status: string;
  hasBillet: boolean;
  hasInvoice: boolean;
  number: string;
  invoiceRef?: string | null;
  /** Período usado na criação (inclusivo). null em agrupamentos antigos e no boleto avulso. */
  periodStart?: string | null;
  periodEnd?: string | null;
}

export interface GroupedProductType {
  code: string;
  name: string;
  price: number;
  quantity: number;
  totalValue: number;
}

export interface CombinedScoreRequest {
  clientId: number;
  startDate: string;
  endDate: string;
  confirmedAt?: string;
}

export interface ClientLastGroupingType {
  clientId: number;
  confirmedAt: string | null;
  totalValue: number | null;
}

export interface PurchaseImageType {
  purchaseId: number;
  purchaseDate: string;
  total: number;
}

export interface ChangeGroupingClientResult {
  message: string;
  transferredPurchases: number;
  /** Itens das compras vinculadas cujo preço foi alterado pela tabela do novo cliente. */
  repricedItems: number;
  /** Compras sem tabela de preços confirmada vigente do novo cliente (preços mantidos). */
  purchasesWithoutPriceTable: number;
  newTotal: number;
}

export interface RecalculateGroupingResult {
  message: string;
  /** Compras do período que foram vinculadas ao agrupamento. */
  addedPurchases: number;
  /** Compras que não atendem mais aos critérios e foram desvinculadas (não excluídas). */
  removedPurchases: number;
  /** Compras vinculadas após o recálculo. */
  totalPurchases: number;
  /** Compras do período que já pertencem a outro agrupamento (não incluídas). */
  purchasesInOtherGroupings: number;
  previousTotal: number;
  newTotal: number;
}
