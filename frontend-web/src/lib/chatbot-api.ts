/* Transport · authenticated SSE client · connect one turn to the chatbot API. */

import { ApiError, api, type ApiClient, SessionChangedError } from "./api-client.ts";
import { parseChatbotEvent, type ChatbotEvent, type ChatbotLocation, type ChatbotRequest } from "./chatbot-contract.ts";
import type { CopyKey } from "./i18n";
import type { FeedbackContext } from "./recommendation-contract";

// Only attach ranking context to places validated by the chatbot contract.
function withFeedback(event: ChatbotEvent, payload: unknown): ChatbotEvent {
  if (event.type !== "places" || !payload || typeof payload !== "object" || !("feedback" in payload)) return event;
  const entries = payload.feedback;
  if (!entries || typeof entries !== "object") return event;
  for (const place of event.places) {
    const row = (entries as Record<string, Partial<FeedbackContext>>)[place.placeId];
    if (typeof row?.requestId !== "string" || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(row.requestId) ||
        typeof row.modelVersion !== "string" || !row.modelVersion || row.modelVersion.length > 128 ||
        typeof row.position !== "number" || !Number.isSafeInteger(row.position) || row.position < 1 || row.position > 100) continue;
    const { requestId, modelVersion, position } = row;
    Object.assign(place, { feedback: { requestId, modelVersion, position } });
  }
  return event;
}

export type ChatbotIssue = { key: CopyKey; retryable: boolean };
export type ChatbotFailure = { status?: number; code?: string };

export function chatbotError(status?: number, code?: string): ChatbotIssue {
  if (status === 429) return { key: "assistant.rateLimited", retryable: true };
  if (status === 401) return { key: "assistant.signIn", retryable: false };
  if (status === 504 && !code) return { key: "assistant.timeout", retryable: true };
  switch (code) {
    case "AI_NOT_CONFIGURED": return { key: "assistant.notConfigured", retryable: false };
    case "QUOTA_EXCEEDED": return { key: "assistant.quotaExceeded", retryable: false };
    case "INVALID_MESSAGE": return { key: "assistant.invalidMessage", retryable: false };
    case "TURN_IN_PROGRESS": return { key: "assistant.turnInProgress", retryable: true };
    case "AI_PROVIDER_ERROR": return { key: "assistant.providerError", retryable: true };
    case "AI_TIMEOUT": return { key: "assistant.timeout", retryable: true };
    case "SERVICE_UNAVAILABLE": return { key: "assistant.serviceUnavailable", retryable: true };
    default: return { key: "assistant.unavailable", retryable: true };
  }
}

export function chatbotFailure(error: unknown): ChatbotFailure {
  return error instanceof ApiError ? { status: error.status, code: error.code } : {};
}

const LOCATION_TIMEOUT = 5_000;

function asksForNearbyPlaces(message: string): boolean {
  const folded = message.toLowerCase().replace(/đ/g, "d").normalize("NFD").replace(/\p{M}/gu, "").replace(/\s+/g, " ");
  // Skip common temporal uses of "gần đây", such as "gần đây mình bận".
  const spatial = folded.replace(/\bgan day,? (?:minh|toi|em) (?:ban|met|hay|thuong|da|dang)\b/g, "");
  return /\b(?:gan toi|gan day|quanh day|gan cho (?:minh|toi)|near me|nearby)\b/.test(spatial);
}

function locateForTurn(signal: AbortSignal): Promise<ChatbotLocation | undefined> {
  const geolocation = globalThis.navigator?.geolocation;
  if (!geolocation || signal.aborted) return Promise.resolve(undefined);

  return new Promise(resolve => {
    function finish(location?: ChatbotLocation) {
      clearTimeout(timer);
      signal.removeEventListener("abort", abort);
      resolve(location);
    }
    const abort = () => finish();
    // The browser's timeout may exclude time spent waiting for permission.
    const timer = setTimeout(abort, LOCATION_TIMEOUT);
    signal.addEventListener("abort", abort, { once: true });
    try {
      geolocation.getCurrentPosition(
        ({ coords: { latitude, longitude } }) => finish({ latitude, longitude }),
        abort,
        { timeout: LOCATION_TIMEOUT, enableHighAccuracy: false },
      );
    } catch {
      finish();
    }
  });
}

// Matches CRLF, LF or a final CR. Skips ordinary text.
const FINAL_LINE_BREAK = /\r\n|\r|\n/g;
// Matches CRLF and LF. Skips a CR at the end of a chunk until the next read.
const BUFFERED_LINE_BREAK = /\r\n|\r(?=[\s\S])|\n/g;

export async function* parseChatbotStream(body: ReadableStream<Uint8Array>): AsyncGenerator<ChatbotEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let type = "";
  let data: string[] = [];
  let ended = false;

  try {
    while (!ended) {
      const { done, value } = await reader.read();
      ended = done;
      buffer += decoder.decode(value, { stream: !done });
      let offset = 0;

      // A trailing CR may be half of CRLF. Keep it with the unfinished line until the next read.
      for (const newline of buffer.matchAll(done ? FINAL_LINE_BREAK : BUFFERED_LINE_BREAK)) {
        const line = buffer.slice(offset, newline.index);
        offset = newline.index + newline[0].length;
        if (!line) {
          let payload: unknown;
          try { payload = JSON.parse(data.join("\n")); } catch { /* Ignore an invalid frame. */ }
          const event = parseChatbotEvent(type, payload);
          type = "";
          data = [];
          if (event) yield withFeedback(event, payload);
        } else {
          const separator = line.indexOf(":");
          const field = separator < 0 ? line : line.slice(0, separator);
          let content = separator < 0 ? "" : line.slice(separator + 1);
          if (content.startsWith(" ")) content = content.slice(1);
          if (field === "event") type = content;
          if (field === "data") data.push(content);
        }
      }
      buffer = buffer.slice(offset);
    }
  } finally {
    if (!ended) await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export async function streamChatbot(
  request: ChatbotRequest,
  onEvent: (event: ChatbotEvent) => void,
  signal: AbortSignal,
  client: ApiClient = api,
): Promise<void> {
  // A late stream from an old session must not update the current transcript.
  const epoch = client.getVersion();
  const checkActive = () => {
    signal.throwIfAborted();
    if (client.getVersion() !== epoch) throw new SessionChangedError();
  };
  checkActive();
  // NFR-15: keep the browser fix in this turn's POST body only.
  const location = request.location ?? (
    client.getSession()?.accessToken && asksForNearbyPlaces(request.message) ? await locateForTurn(signal) : undefined
  );
  checkActive();
  const body = JSON.stringify(location ? { ...request, location } : request);
  const send = async (accessToken: string | undefined) => {
    checkActive();
    if (!accessToken) throw new ApiError("Chatbot session unavailable", 401);
    const response = await fetch(`${client.baseUrl}/api/chatbot/messages`, {
      method: "POST",
      headers: {
        Accept: "text/event-stream",
        "Content-Type": "application/json",
        Authorization: `Bearer ${accessToken}`,
      },
      body,
      cache: "no-store",
      redirect: "error",
      signal,
    });
    if (client.getVersion() !== epoch || signal.aborted) await response.body?.cancel().catch(() => {});
    checkActive();
    return response;
  };

  const accessToken = client.getSession()?.accessToken;
  let response = await send(accessToken);
  if (response.status === 401 && accessToken) {
    await response.body?.cancel().catch(() => {});
    checkActive();
    await client.refreshAfterUnauthorized(accessToken, epoch);
    response = await send(client.getSession()?.accessToken);
  }
  const mediaType = response.headers.get("content-type")?.split(";")[0].trim().toLowerCase();
  if (!response.ok || !response.body || mediaType !== "text/event-stream") {
    await response.body?.cancel().catch(() => {});
    throw new ApiError("Chatbot stream unavailable", response.status);
  }

  // A terminal frame ends the request. An early EOF can be retried without sending a partial answer as history.
  for await (const event of parseChatbotStream(response.body)) {
    checkActive();
    if (event.type === "error") throw new ApiError("Chatbot turn failed", response.status, event.code);
    onEvent(event);
    if (event.type === "done") return;
  }
  checkActive();
  throw new ApiError("Chatbot stream ended early", response.status);
}
