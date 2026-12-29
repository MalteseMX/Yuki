import {
  YukiWsClient as CoreYukiWsClient,
  type WsConnectionState,
} from '@yuki/core/ws';
import { getWsBaseUrl } from '@/lib/api/client';
import { yukiApi } from '@/lib/api/yuki';
import type { WSEnvelope } from '@/lib/types/api';

export type { WsConnectionState };

interface WsClientCallbacks {
  onEvent: (event: WSEnvelope) => void;
  onStateChange: (state: WsConnectionState) => void;
  onConnected?: (reconnected: boolean) => void;
}

export class YukiWsClient extends CoreYukiWsClient {
  constructor(callbacks: WsClientCallbacks) {
    super({
      getWsBaseUrl,
      issueWsTicket: () => yukiApi.issueWsTicket(),
      onEvent: callbacks.onEvent,
      onStateChange: callbacks.onStateChange,
      onConnected: callbacks.onConnected,
    });
  }
}
