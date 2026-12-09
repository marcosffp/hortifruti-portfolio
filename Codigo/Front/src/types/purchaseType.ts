export interface PurchaseType {
  id: number;
  purchaseDate: string;
  total: number;
  updatedAt: string;
  /** null quando a compra não está vinculada a nenhum agrupamento. */
  combinedScoreId: number | null;
}

export interface ChangePurchaseClientResult {
  purchase: PurchaseType;
  /** Itens cujo preço foi alterado pela tabela de preços do novo cliente. */
  repricedItems: number;
  /** Se o novo cliente tem tabela de preços confirmada vigente na data da compra. */
  newClientHasPriceTable: boolean;
}

export interface DuplicatePurchaseResult {
  purchase: PurchaseType;
  imageNotCopied: boolean;
}

export interface InvoiceProductType {
  id: number;
  code: string;
  name: string;
  price: number;
  quantity: number;
  unitType: string;
}

export interface InvoiceProductUpdate {
  code?: string;
  name?: string;
  price?: number;
  quantity?: number;
  unitType?: string;
}

export interface FiscalProductType {
  code: string;
  description: string;
  unidadeComercial: string;
}

export interface ManualPurchaseItemRequest {
  code: string;
  quantity: number;
  price: number;
}

export interface ManualPurchaseRequest {
  clientId: number;
  purchaseDate: string;
  items: ManualPurchaseItemRequest[];
}
