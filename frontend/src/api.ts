// Client for the local EspaceLib client application (WebSocket).
// The browser never talks to the booking server directly: it talks to the
// client application on 127.0.0.1, which calls the server through CORBA.

export interface User {
  username: string;
  fullName: string;
  email: string;
  phone: string;
  category: string;
  role: "MEMBER" | "ADMIN";
}

export type BookingMode = "WHOLE" | "SEAT" | "FREE";

export interface Room {
  roomId: string;
  name: string;
  type: string;
  bookingMode: BookingMode;
  allowedCategories: string[];
  capacity: number;
  equipment: string;
  description: string;
  open: boolean;
}

export interface Slot {
  slot: number;
  label: string;
  free: boolean;
  mine: boolean;
  past: boolean;
  freeSeats: number;
  totalSeats: number;
}

export interface Seat {
  seat: number;
  free: boolean;
  mine: boolean;
}

export interface Zone {
  zoneId: string;
  name: string;
  capacity: number;
  count: number;
  updatedAt: number;
  sensorId: string;
}

export interface Booking {
  bookingId: string;
  roomId: string;
  roomName: string;
  date: string;
  slot: number;
  slotLabel: string;
  seat: number;
  username: string;
  fullName: string;
  participants: number;
  purpose: string;
  status: "CONFIRMED" | "CANCELLED" | "COMPLETED";
  createdAt: number;
}

export interface ServerInfo {
  name: string;
  openingHour: number;
  slotCount: number;
  maxDaysAhead: number;
}

export interface SlotEvent {
  type: "slotChanged";
  roomId: string;
  date: string;
  slot: number;
  status: string;
}

export interface OccupancyEvent {
  type: "occupancy";
  zoneId: string;
  count: number;
  capacity: number;
}

export class ApiError extends Error {
  constructor(public code: string, message: string) {
    super(message);
  }
}

type Pending = { resolve: (v: any) => void; reject: (e: Error) => void; timer: number };

export class Client {
  private ws?: WebSocket;
  private nextId = 1;
  private pending = new Map<number, Pending>();
  private eventListeners = new Set<(e: SlotEvent) => void>();
  private occListeners = new Set<(e: OccupancyEvent) => void>();
  private connListeners = new Set<(ok: boolean) => void>();
  private closed = false;

  constructor(private url: string) {}

  connect() {
    this.closed = false;
    const ws = new WebSocket(this.url);
    this.ws = ws;
    ws.onopen = () => this.connListeners.forEach((l) => l(true));
    ws.onclose = () => {
      this.connListeners.forEach((l) => l(false));
      this.pending.forEach((p) => {
        clearTimeout(p.timer);
        p.reject(new ApiError("DISCONNECTED", "Connexion à l'application cliente perdue"));
      });
      this.pending.clear();
      if (!this.closed) setTimeout(() => this.connect(), 2000);
    };
    ws.onmessage = (ev) => {
      let d: any;
      try {
        d = JSON.parse(ev.data);
      } catch {
        return;
      }
      if (d.id !== undefined && this.pending.has(d.id)) {
        const p = this.pending.get(d.id)!;
        this.pending.delete(d.id);
        clearTimeout(p.timer);
        if (d.type === "error") p.reject(new ApiError(d.code, d.message));
        else p.resolve(d);
        return;
      }
      if (d.type === "slotChanged") this.eventListeners.forEach((l) => l(d));
      if (d.type === "occupancy") this.occListeners.forEach((l) => l(d));
    };
  }

  close() {
    this.closed = true;
    this.ws?.close();
  }

  onSlotChanged(l: (e: SlotEvent) => void) {
    this.eventListeners.add(l);
    return () => {
      this.eventListeners.delete(l);
    };
  }

  onOccupancy(l: (e: OccupancyEvent) => void) {
    this.occListeners.add(l);
    return () => {
      this.occListeners.delete(l);
    };
  }

  onConnection(l: (ok: boolean) => void) {
    this.connListeners.add(l);
    return () => {
      this.connListeners.delete(l);
    };
  }

  request<T = any>(type: string, body: Record<string, unknown> = {}, timeoutMs = 20000): Promise<T> {
    return new Promise((resolve, reject) => {
      if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
        reject(new ApiError("DISCONNECTED", "Application cliente non connectée"));
        return;
      }
      const id = this.nextId++;
      const timer = window.setTimeout(() => {
        this.pending.delete(id);
        reject(new ApiError("TIMEOUT", "Le serveur n'a pas répondu à temps"));
      }, timeoutMs);
      this.pending.set(id, { resolve, reject, timer });
      this.ws.send(JSON.stringify({ ...body, type, id }));
    });
  }

  info() { return this.request<ServerInfo>("info"); }
  register(data: Record<string, string>) { return this.request("register", data, 60000); }
  login(username: string, password: string) {
    return this.request<{ user: User }>("login", { username, password }, 60000);
  }
  logout() { return this.request("logout"); }
  rooms() { return this.request<{ rooms: Room[] }>("rooms").then((r) => r.rooms); }
  availability(roomId: string, date: string) {
    return this.request<{ slots: Slot[] }>("availability", { roomId, date }).then((r) => r.slots);
  }
  seats(roomId: string, date: string, slot: number) {
    return this.request<{ seats: Seat[] }>("seats", { roomId, date, slot }).then((r) => r.seats);
  }
  occupancy() { return this.request<{ zones: Zone[] }>("occupancy").then((r) => r.zones); }
  book(roomId: string, date: string, slot: number, seat: number, participants: number, purpose: string) {
    return this.request<{ booking: Booking }>("book", { roomId, date, slot, seat, participants, purpose }).then((r) => r.booking);
  }
  cancel(bookingId: string) { return this.request("cancel", { bookingId }); }
  myBookings() { return this.request<{ bookings: Booking[] }>("myBookings").then((r) => r.bookings); }
  allBookings(date: string) {
    return this.request<{ bookings: Booking[] }>("allBookings", { date }).then((r) => r.bookings);
  }
  saveRoom(room: Room) { return this.request("saveRoom", { room }); }
  stats() {
    return this.request<{ stats: { roomId: string; roomName: string; confirmed: number; cancelled: number }[] }>("stats")
      .then((r) => r.stats);
  }
  audit(limit = 100) {
    return this.request<{ entries: { time: number; username: string; action: string; details: string }[] }>("audit", { limit })
      .then((r) => r.entries);
  }
  stressTest(roomId: string, date: string, slot: number, seat: number, threads: number) {
    return this.request<StressResult>("stressTest", { roomId, date, slot, seat, threads }, 120000);
  }
}

export interface StressResult {
  threads: number;
  success: number;
  slotTaken: number;
  errors: number;
  totalMs: number;
  results: { request: number; thread: string; outcome: string; detail: string; ms: number }[];
}

export async function resolveWsUrl(): Promise<string> {
  const q = new URLSearchParams(window.location.search).get("ws");
  if (q && /^\d{2,5}$/.test(q)) return `ws://127.0.0.1:${q}`;
  try {
    const r = await fetch("/config.json");
    if (r.ok) {
      const c = await r.json();
      if (typeof c.wsPort === "number") return `ws://127.0.0.1:${c.wsPort}`;
    }
  } catch {
    /* dev server */
  }
  return "ws://127.0.0.1:7001";
}

// ------------------------------------------------------------ French labels

export const ROOM_TYPES: Record<string, string> = {
  CONFERENCE: "Conférence",
  MULTIMEDIA: "Multimédia",
  COMPUTER_LAB: "Salle de TP",
  COMPUTER_OPEN: "Postes en libre-service",
  MEETING: "Réunion",
  READING: "Lecture",
  LIBRARY: "Bibliothèque",
  OTHER: "Autre",
};

export const ROOM_ICONS: Record<string, string> = {
  CONFERENCE: "🎤",
  MULTIMEDIA: "🎬",
  COMPUTER_LAB: "🖥️",
  COMPUTER_OPEN: "💻",
  MEETING: "👥",
  READING: "📖",
  LIBRARY: "📚",
  OTHER: "🚪",
};

export const MODES: Record<string, string> = {
  WHOLE: "Salle entière",
  SEAT: "Par poste",
  FREE: "Accès libre (capteurs)",
};

export const CATEGORIES: Record<string, string> = {
  STUDENT: "Étudiant(e)",
  TEACHER: "Enseignant(e)",
  STAFF: "Personnel",
};

/** "enseignants et personnel" */
export function whoMayBook(cats: string[]) {
  const n: string[] = [];
  if (cats.includes("STUDENT")) n.push("étudiants");
  if (cats.includes("TEACHER")) n.push("enseignants");
  if (cats.includes("STAFF")) n.push("personnel");
  if (n.length === 3) return "tous les membres";
  return n.length === 2 ? `${n[0]} et ${n[1]}` : n[0] ?? "administrateurs";
}

export const STATUS: Record<string, string> = {
  CONFIRMED: "Confirmée",
  CANCELLED: "Annulée",
  COMPLETED: "Passée",
};

export function isoDate(d: Date) {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

export function frenchDate(iso: string, long = false) {
  const [y, m, d] = iso.split("-").map(Number);
  const date = new Date(y, m - 1, d);
  return date.toLocaleDateString("fr-FR", long
    ? { weekday: "long", day: "numeric", month: "long", year: "numeric" }
    : { weekday: "short", day: "numeric", month: "short" });
}
