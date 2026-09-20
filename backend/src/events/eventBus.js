import { EventEmitter } from "events";
import { nowIso } from "../utils/ids.js";

class OrchestrationEventBus {
  constructor() {
    this.emitter = new EventEmitter();
    this.emitter.setMaxListeners(100);
    // In-memory buffer of events per requestId: Map<requestId, Array<event>>
    this.history = new Map();
    // Active cleanup timers: Map<requestId, Timeout>
    this.cleanupTimers = new Map();
  }

  emitEvent(requestId, event) {
    if (!requestId) return;
    const enrichedEvent = {
      requestId,
      timestamp: event.timestamp || nowIso(),
      ...event,
    };

    if (!this.history.has(requestId)) {
      this.history.set(requestId, []);
    }
    this.history.get(requestId).push(enrichedEvent);

    this.emitter.emit(`request:${requestId}`, enrichedEvent);
    this.emitter.emit("event", enrichedEvent);
    return enrichedEvent;
  }

  subscribe(requestId, listener) {
    if (!requestId || typeof listener !== "function") return () => {};

    // If there's a scheduled cleanup for this requestId, cancel it while active
    if (this.cleanupTimers.has(requestId)) {
      clearTimeout(this.cleanupTimers.get(requestId));
      this.cleanupTimers.delete(requestId);
    }

    const eventName = `request:${requestId}`;
    this.emitter.on(eventName, listener);

    // Replay any events that have already been emitted
    const pastEvents = this.history.get(requestId) || [];
    for (const ev of pastEvents) {
      try {
        listener(ev);
      } catch (err) {
        console.error("Error replaying event to subscriber:", err);
      }
    }

    return () => this.unsubscribe(requestId, listener);
  }

  unsubscribe(requestId, listener) {
    if (!requestId || typeof listener !== "function") return;
    this.emitter.off(`request:${requestId}`, listener);
  }

  getEvents(requestId) {
    return this.history.get(requestId) || [];
  }

  cleanup(requestId, delayMs = 120000) {
    if (!requestId) return;
    if (this.cleanupTimers.has(requestId)) {
      clearTimeout(this.cleanupTimers.get(requestId));
    }
    const timer = setTimeout(() => {
      this.history.delete(requestId);
      this.emitter.removeAllListeners(`request:${requestId}`);
      this.cleanupTimers.delete(requestId);
    }, delayMs);
    this.cleanupTimers.set(requestId, timer);
  }
}

export const eventBus = new OrchestrationEventBus();
