import { FormEvent, useState } from "react";
import { ApiError, CATEGORIES, Client, ServerInfo, User } from "../api";

interface Props {
  client: Client;
  info: ServerInfo;
  onLogin: (u: User) => void;
  notify: (t: string, k?: "ok" | "err" | "info") => void;
}

export default function AuthScreen({ client, info, onLogin, notify }: Props) {
  const [mode, setMode] = useState<"login" | "register">("login");
  const [form, setForm] = useState({
    username: "", password: "", confirm: "", fullName: "", email: "", phone: "", category: "STUDENT",
  });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value });

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    if (mode === "register" && form.password !== form.confirm) {
      setError("Les mots de passe ne correspondent pas");
      return;
    }
    setBusy(true);
    try {
      if (mode === "register") {
        await client.register({
          username: form.username.trim().toLowerCase(), password: form.password, fullName: form.fullName,
          email: form.email, phone: form.phone, category: form.category,
        });
        notify("Compte créé. Vous pouvez maintenant vous connecter.", "ok");
        setMode("login");
        setForm({ ...form, password: "", confirm: "" });
      } else {
        const r = await client.login(form.username.trim().toLowerCase(), form.password);
        onLogin(r.user);
      }
    } catch (err) {
      setError((err as ApiError).message);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="center-screen auth-bg">
      <div className="auth-wrap">
        <div className="auth-side">
          <div className="logo big">
            <span className="logo-mark">🏛️</span>
            <div>
              <div className="logo-title">EspaceLib</div>
              <div className="logo-sub">{info.name}</div>
            </div>
          </div>
          <p>Réservez en ligne les espaces de la médiathèque : salles de réunion, postes informatiques en libre-service, et pour les enseignants la salle de conférence, la salle multimédia et les salles de TP.</p>
          <ul>
            <li>Ouverture de {String(info.openingHour).padStart(2, "0")}:00 à {info.openingHour + info.slotCount}:00, créneaux d'une heure</li>
            <li>Réservation jusqu'à {info.maxDaysAhead} jours à l'avance</li>
            <li>Affluence de la salle de lecture et de la bibliothèque en direct</li>
          </ul>
        </div>
        <form className="card auth" onSubmit={submit}>
          <div className="seg">
            <button type="button" className={mode === "login" ? "active" : ""} onClick={() => { setMode("login"); setError(null); }}>Connexion</button>
            <button type="button" className={mode === "register" ? "active" : ""} onClick={() => { setMode("register"); setError(null); }}>Créer un compte</button>
          </div>
          <label>Nom d'utilisateur<input value={form.username} onChange={set("username")} autoComplete="username" required autoFocus /></label>
          {mode === "register" && (
            <>
              <label>Nom complet<input value={form.fullName} onChange={set("fullName")} required /></label>
              <div className="row2">
                <label>E-mail<input type="email" value={form.email} onChange={set("email")} required /></label>
                <label>Téléphone<input value={form.phone} onChange={set("phone")} placeholder="facultatif" /></label>
              </div>
              <label>Catégorie
                <select value={form.category} onChange={set("category")}>
                  {Object.entries(CATEGORIES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
                </select>
              </label>
            </>
          )}
          <label>Mot de passe<input type="password" value={form.password} onChange={set("password")}
            autoComplete={mode === "login" ? "current-password" : "new-password"} required minLength={8} /></label>
          {mode === "register" && (
            <label>Confirmer le mot de passe<input type="password" value={form.confirm} onChange={set("confirm")} required minLength={8} /></label>
          )}
          {error && <div className="error">{error}</div>}
          <button type="submit" disabled={busy}>
            {busy ? "Veuillez patienter…" : mode === "login" ? "Se connecter" : "Créer mon compte"}
          </button>
          <p className="hint">🔒 Votre mot de passe est chiffré avant d'être envoyé au serveur, puis stocké uniquement sous forme de hachage Argon2id.</p>
        </form>
      </div>
    </div>
  );
}
