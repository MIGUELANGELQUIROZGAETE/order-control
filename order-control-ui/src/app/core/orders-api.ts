import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

/** Orden tal como la devuelve order-api (contrato de órdenes). */
export interface Order {
  id: number;
  productId: number;
  productName: string;
  quantity: number;
  unitPrice: number;
  total: number;
  status: string;
  createdAt: string;
}

export interface CreateOrderInput {
  productId: number;
  quantity: number;
}

/** Rutas relativas: en dev las atiende proxy.conf.json y en cluster el gateway APISIX. */
const BASE_URL = '/api/orders';

/**
 * UUID v4 para el header Idempotency-Key. No usa `crypto.randomUUID()` porque solo existe en
 * contextos seguros (HTTPS o localhost) y la UI también se sirve por http en el cluster local.
 */
export function newIdempotencyKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40; // versión 4
  bytes[8] = (bytes[8] & 0x3f) | 0x80; // variante RFC 4122
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

@Injectable({ providedIn: 'root' })
export class OrdersApi {
  private readonly http = inject(HttpClient);

  list() {
    return this.http.get<Order[]>(BASE_URL);
  }

  /** Repetir la misma `idempotencyKey` devuelve la misma orden en vez de crear otra. */
  create(input: CreateOrderInput, idempotencyKey: string) {
    return this.http.post<Order>(BASE_URL, input, {
      headers: { 'Idempotency-Key': idempotencyKey },
    });
  }
}
