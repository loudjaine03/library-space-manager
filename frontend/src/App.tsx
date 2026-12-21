import { useCallback, useEffect, useState } from "react";
import { ApiError, Client, ServerInfo, User, resolveWsUrl, CATEGORIES } from "./api";
import AuthScreen from "./components/AuthScreen";
import RoomsPage from "./components/RoomsPage";
import MyBookingsPage from "./components/MyBookingsPage";
import AdminPage from "./components/AdminPage";
import OccupancyPage from "./components/OccupancyPage";

type Tab = "rooms" | "live" | "mine" | "admin";

export default function App() {
  const [client, setClient] = useState<Client | null>(null);
  const [connected, setConnected] = useState(false);
  const [info, setInfo] = useState<ServerInfo | null>(null);
  const [serverError, setServerError] = useState<string | null>(null);
  const [user, setUser] = useState<User | null>(null);
  const [tab, setTab] = useState<Tab>("rooms");
  const [toast, setToast] = useState<{ text: string; kind: "ok" | "err" | "info" } | null>(null);

  const notify = useCallback((text: string, kind: "ok" | "err" | "info" = "info") => {
    setToast({ text, kind });
    window.setTimeout(() => setToast((t) => (t?.text === text ? null : t)), 4500);
  }, []);

  /** Shows an error; returns to the login screen when the session expired. */
  const fail = useCallback((e: unknown) => {
    const err = e as ApiError;
    if (err.code === "NOT_AUTHORIZED" && err.message.startsWith("Session")) setUser(null);
    notify(err.message || "Erreur", "err");
  }, [notify]);

  useEffect(() => {
    let c: Client | null = null;
    let cancelled = false;
    resolveWsUrl().then((url) => {
      if (cancelled) return;
      c = new Client(url);
      c.onConnection((ok) => {
        setConnected(ok);
        if (!ok) setUser(null);
        if (ok) {
          c!.info().then((i) => { setInfo(i); setServerError(null); })
            .catch((e) => setServerError((e as Error).message));
        }
      });
      setClient(c);
      c.connect();
    });
    return () => {
      cancelled = true;
      c?.close();
    };
  }, []);

  const retryServer = () => {
    client?.info().then((i) => { setInfo(i); setServerError(null); }).catch((e) => setServerError((e as Error).message));
  };

  const logout = async () => {
    try { await client?.logout(); } catch { /* ignore */ }
    setUser(null);
    setTab("rooms");
  };

  if (!client || !connected) {
    return (
      <div className="center-screen">
        <div className="card narrow">
          <Logo />
          <p className="muted">Connexion à l'application cliente…</p>
          <p className="hint">Vérifiez que le client est lancé (<code>scripts\run-client.bat</code>).</p>
        </div>
      </div>
    );
  }

  if (!info) {
    return (
      <div className="center-screen">
        <div className="card narrow">
          <Logo />
          <p className="error">{serverError ?? "Connexion au serveur de réservation…"}</p>
          <p className="hint">Vérifiez que le serveur est lancé (<code>scripts\run-server.bat</code>).</p>
          <button onClick={retryServer}>Réessayer</button>
        </div>
      </div>
    );
  }

  if (!user) {
    return (
      <>
        <AuthScreen client={client} info={info} onLogin={(u) => { setUser(u); setTab("rooms"); }} notify={notify} />
        {toast && <div className={"toast " + toast.kind}>{toast.text}</div>}
      </>
    );
  }

  return (
    <div className="app">
      <header className="topbar">
        <Logo small />
        <nav className="tabs">
          <button className={tab === "rooms" ? "active" : ""} onClick={() => setTab("rooms")}>Réserver</button>
          <button className={tab === "live" ? "active" : ""} onClick={() => setTab("live")}>Affluence en direct</button>
          <button className={tab === "mine" ? "active" : ""} onClick={() => setTab("mine")}>Mes réservations</button>
          {user.role === "ADMIN" && (
            <button className={tab === "admin" ? "active" : ""} onClick={() => setTab("admin")}>Administration</button>
          )}
        </nav>
        <div className="who">
          <div className="who-name">{user.fullName}</div>
          <div className="who-role">
            {user.role === "ADMIN" ? "Administrateur" : CATEGORIES[user.category] ?? user.category} · {user.username}
          </div>
        </div>
        <button className="ghost" onClick={logout}>Déconnexion</button>
      </header>
      <main className="content">
        {tab === "rooms" && <RoomsPage client={client} info={info} user={user} notify={notify} fail={fail} />}
        {tab === "live" && <OccupancyPage client={client} fail={fail} />}
        {tab === "mine" && <MyBookingsPage client={client} notify={notify} fail={fail} />}
        {tab === "admin" && user.role === "ADMIN" && <AdminPage client={client} info={info} notify={notify} fail={fail} />}
      </main>
      {toast && <div className={"toast " + toast.kind}>{toast.text}</div>}
    </div>
  );
}

function Logo({ small }: { small?: boolean }) {
  return (
    <div className={"logo" + (small ? " small" : "")}>
      <span className="logo-mark">🏛️</span>
      <div>
        <div className="logo-title">EspaceLib</div>
        <div className="logo-sub">Médiathèque universitaire · Réservation des espaces</div>
      </div>
    </div>
  );
}
