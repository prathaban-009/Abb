import React, { useState, useEffect, useRef, useCallback } from 'react';
import {
  Activity, AlertCircle, BarChart3, Database, LayoutDashboard,
  List, Settings, ShieldCheck, Search, Bell, Filter, Bot,
  Send, Clock, RefreshCw, Download, Play, Square, Server,
  Cpu, Layers, GitBranch, Zap, ChevronDown, X, CheckCircle,
  AlertTriangle, Info, Terminal, FileText, Eye, TrendingUp
} from 'lucide-react';
import {
  LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip,
  ResponsiveContainer, BarChart, Bar, PieChart, Pie, Cell, Legend,
  AreaChart, Area
} from 'recharts';

// ─── Constants ───────────────────────────────────────────────────────────────
const INGESTION_BASE = 'http://localhost:8085/api/v1';
const PROCESSOR_BASE = 'http://localhost:8086/api/v1';

const LEVEL_COLORS = { ERROR: '#ef4444', WARN: '#f59e0b', INFO: '#3b82f6', DEBUG: '#6b7280' };
const REPORT_INTERVALS = [1, 2, 3, 5, 10, 30, 60];

// ─── Utility helpers ─────────────────────────────────────────────────────────
const levelBadge = (level) => {
  const cls = { ERROR: 'badge-error', WARN: 'badge-warn', INFO: 'badge-info', DEBUG: 'badge-debug' };
  return <span className={`badge ${cls[level] || 'badge-info'}`}>{level || '?'}</span>;
};

const fmtTime = (ts) => {
  if (!ts) return '—';
  try { return new Date(ts).toLocaleTimeString(); } catch { return ts; }
};

const fmtDateTime = (ts) => {
  if (!ts) return '—';
  try { return new Date(ts).toLocaleString(); } catch { return ts; }
};

const api = async (url, opts = {}) => {
  const res = await fetch(url, { headers: { 'Content-Type': 'application/json' }, ...opts });
  if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
  return res.json();
};

// ─── Sub-components ───────────────────────────────────────────────────────────
function StatCard({ label, value, icon: Icon, color, sub }) {
  return (
    <div className="stat-card">
      <div className="stat-header">
        <div className="stat-icon"><Icon size={22} color={color} /></div>
      </div>
      <p className="stat-value">{value}</p>
      <p className="stat-label">{label}</p>
      {sub && <p style={{ fontSize: '0.75rem', color: 'var(--text-secondary)', marginTop: 4 }}>{sub}</p>}
    </div>
  );
}

// ─── Smart Filter Bar ─────────────────────────────────────────────────────────
/**
 * A reusable advanced filter bar that auto-populates dropdowns from
 * the /api/v1/logs/values endpoint.
 */
function FilterBar({ value, onChange, onSearch, loading, extraFields = [] }) {
  const [services, setServices] = useState([]);
  const [environments, setEnvironments] = useState([]);
  const [hosts, setHosts] = useState([]);
  const [showAdvanced, setShowAdvanced] = useState(false);

  useEffect(() => {
    const load = async () => {
      try {
        const [svcs, envs, hs] = await Promise.all([
          api(`${PROCESSOR_BASE}/logs/values?field=service`).catch(() => []),
          api(`${PROCESSOR_BASE}/logs/values?field=environment`).catch(() => []),
          api(`${PROCESSOR_BASE}/logs/values?field=host`).catch(() => []),
        ]);
        setServices(svcs);
        setEnvironments(envs);
        setHosts(hs);
      } catch {}
    };
    load();
  }, []);

  const set = (key, val) => onChange({ ...value, [key]: val });

  return (
    <div style={{ marginBottom: 20 }}>
      {/* Primary filters row */}
      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
        {/* Service dropdown */}
        <div style={{ position: 'relative' }}>
          <select className="filter-input" value={value.service || ''}
            onChange={e => set('service', e.target.value)}>
            <option value="">All Services</option>
            {services.map(s => <option key={s} value={s}>{s}</option>)}
          </select>
        </div>

        {/* Level multi-select (checkboxes in a dropdown) */}
        <LevelFilterDropdown value={value.levels || []} onChange={levels => set('levels', levels)} />

        {/* Full-text search */}
        <input className="filter-input" placeholder="🔍 Search message…" value={value.q || ''}
          onChange={e => set('q', e.target.value)}
          onKeyDown={e => { if (e.key === 'Enter') onSearch?.(); }}
          style={{ minWidth: 200, flexGrow: 1 }} />

        <button className="btn-small btn-accent" onClick={() => setShowAdvanced(s => !s)}>
          <Filter size={13} /> {showAdvanced ? 'Less' : 'More filters'}
        </button>

        {onSearch && (
          <button className="btn-primary" onClick={onSearch} disabled={loading} style={{ whiteSpace: 'nowrap' }}>
            {loading ? 'Searching…' : <><Search size={14} /> Search</>}
          </button>
        )}
      </div>

      {/* Advanced filters row */}
      {showAdvanced && (
        <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginTop: 10, padding: '12px 14px', background: 'var(--bg-secondary)', borderRadius: 10, border: '1px solid var(--border)' }}>
          <div>
            <label className="input-label">Environment</label>
            <select className="filter-input" value={value.environment || ''} onChange={e => set('environment', e.target.value)}>
              <option value="">Any</option>
              {environments.map(e => <option key={e} value={e}>{e}</option>)}
            </select>
          </div>
          <div>
            <label className="input-label">Host</label>
            <select className="filter-input" value={value.host || ''} onChange={e => set('host', e.target.value)}>
              <option value="">Any</option>
              {hosts.map(h => <option key={h} value={h}>{h}</option>)}
            </select>
          </div>
          <div>
            <label className="input-label">Container</label>
            <input className="filter-input" placeholder="container name…" value={value.containerName || ''}
              onChange={e => set('containerName', e.target.value)} />
          </div>
          <div>
            <label className="input-label">Trace ID</label>
            <input className="filter-input" placeholder="trace-id…" value={value.traceId || ''}
              onChange={e => set('traceId', e.target.value)} />
          </div>
          <div>
            <label className="input-label">From (ISO-8601)</label>
            <input className="filter-input" placeholder="2026-05-01T00:00:00Z" value={value.from || ''}
              onChange={e => set('from', e.target.value)} />
          </div>
          <div>
            <label className="input-label">To (ISO-8601)</label>
            <input className="filter-input" placeholder="2026-05-31T23:59:59Z" value={value.to || ''}
              onChange={e => set('to', e.target.value)} />
          </div>
          {/* Clear all */}
          <div style={{ display: 'flex', alignItems: 'flex-end' }}>
            <button className="btn-small" onClick={() => onChange({})}
              style={{ background: 'rgba(239,68,68,0.12)', color: '#ef4444', border: '1px solid rgba(239,68,68,0.3)' }}>
              <X size={12} /> Clear
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

/** Level multi-select pill dropdown */
function LevelFilterDropdown({ value, onChange }) {
  const [open, setOpen] = useState(false);
  const ref = useRef(null);
  const LEVELS = ['ERROR', 'WARN', 'INFO', 'DEBUG'];

  useEffect(() => {
    const handler = (e) => { if (ref.current && !ref.current.contains(e.target)) setOpen(false); };
    document.addEventListener('mousedown', handler);
    return () => document.removeEventListener('mousedown', handler);
  }, []);

  const toggle = (level) => {
    onChange(value.includes(level) ? value.filter(l => l !== level) : [...value, level]);
  };

  const label = value.length === 0 ? 'All Levels' :
    value.length === 1 ? value[0] : `${value.length} levels`;

  return (
    <div ref={ref} style={{ position: 'relative' }}>
      <button className="filter-input" onClick={() => setOpen(o => !o)}
        style={{ cursor: 'pointer', display: 'flex', alignItems: 'center', gap: 6, minWidth: 130, justifyContent: 'space-between' }}>
        <span style={{ color: value.length > 0 ? LEVEL_COLORS[value[0]] || 'var(--primary)' : 'var(--text-secondary)' }}>
          {label}
        </span>
        <ChevronDown size={13} />
      </button>
      {open && (
        <div style={{
          position: 'absolute', top: '100%', left: 0, zIndex: 100,
          background: 'var(--bg-card)', border: '1px solid var(--border)',
          borderRadius: 10, padding: '8px', marginTop: 4, minWidth: 150,
          boxShadow: '0 8px 32px rgba(0,0,0,0.4)'
        }}>
          {LEVELS.map(level => (
            <label key={level} style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '6px 8px', cursor: 'pointer', borderRadius: 6 }}
              className="log-row">
              <input type="checkbox" checked={value.includes(level)} onChange={() => toggle(level)}
                style={{ accentColor: LEVEL_COLORS[level] }} />
              <span className={`badge badge-${level.toLowerCase()}`}>{level}</span>
            </label>
          ))}
          {value.length > 0 && (
            <button onClick={() => { onChange([]); setOpen(false); }}
              style={{ width: '100%', marginTop: 4, padding: '4px 8px', fontSize: '0.75rem',
                background: 'rgba(255,255,255,0.05)', border: 'none', color: 'var(--text-secondary)',
                borderRadius: 6, cursor: 'pointer' }}>
              Clear
            </button>
          )}
        </div>
      )}
    </div>
  );
}

// ─── Live Logs Panel ──────────────────────────────────────────────────────────
function LiveLogsPanel() {
  const [logs, setLogs] = useState([]);
  const [filter, setFilter] = useState({});
  const [paused, setPaused] = useState(false);
  const [selectedLog, setSelectedLog] = useState(null);
  const pausedRef = useRef(false);
  const [sseStatus, setSseStatus] = useState('connecting');

  useEffect(() => { pausedRef.current = paused; }, [paused]);

  useEffect(() => {
    let es;
    let retryDelay = 1000;
    let retryTimer;
    let unmounted = false;

    const connect = () => {
      if (unmounted) return;
      setSseStatus('connecting');
      es = new EventSource(`${PROCESSOR_BASE}/stream/logs`);

      es.addEventListener('connected', () => {
        setSseStatus('connected');
        retryDelay = 1000;
      });

      es.addEventListener('log', (e) => {
        if (pausedRef.current) return;
        try {
          const d = JSON.parse(e.data);
          setLogs(prev => [{ ...d, _id: Date.now() + Math.random() }, ...prev].slice(0, 500));
        } catch {}
      });

      es.onerror = () => {
        es.close();
        if (unmounted) return;
        setSseStatus('reconnecting');
        retryTimer = setTimeout(() => {
          retryDelay = Math.min(retryDelay * 2, 30_000);
          connect();
        }, retryDelay);
      };
    };

    connect();
    return () => {
      unmounted = true;
      clearTimeout(retryTimer);
      es?.close();
    };
  }, []);

  // Apply client-side filters on the live stream
  const filtered = logs.filter(l => {
    if (filter.service && !l.service?.toLowerCase().includes(filter.service.toLowerCase())) return false;
    if (filter.levels?.length > 0 && !filter.levels.includes(l.level)) return false;
    if (filter.q && !l.message?.toLowerCase().includes(filter.q.toLowerCase())) return false;
    if (filter.environment && l.environment !== filter.environment) return false;
    if (filter.host && l.host !== filter.host) return false;
    if (filter.containerName && !l.containerName?.includes(filter.containerName)) return false;
    return true;
  });

  return (
    <div>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 16, flexWrap: 'wrap' }}>
        <span style={{
          fontSize: '0.75rem', fontWeight: 600,
          color: sseStatus === 'connected' ? '#10b981' : sseStatus === 'reconnecting' ? '#f59e0b' : '#6b7280',
          display: 'flex', alignItems: 'center', gap: 6
        }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: 'currentColor', display: 'inline-block' }} />
          {sseStatus}
        </span>
        <span style={{ color: 'var(--text-secondary)', fontSize: '0.8rem' }}>
          {filtered.length}/{logs.length} logs
        </span>
        <button className={`btn-small ${paused ? 'btn-danger' : 'btn-accent'}`}
          onClick={() => setPaused(p => !p)} style={{ marginLeft: 'auto' }}>
          {paused ? <><Play size={14} /> Resume</> : <><Square size={14} /> Pause</>}
        </button>
        <button className="btn-small" onClick={() => setLogs([])}
          style={{ background: 'rgba(239,68,68,0.12)', color: '#ef4444', border: '1px solid rgba(239,68,68,0.2)' }}>
          <X size={13} /> Clear
        </button>
      </div>

      <FilterBar value={filter} onChange={setFilter} />

      <div className="table-container" style={{ maxHeight: 540, overflowY: 'auto' }}>
        <table className="log-table">
          <thead>
            <tr>
              <th style={{ width: 80 }}>Time</th>
              <th>Service</th>
              <th style={{ width: 70 }}>Level</th>
              <th>Message</th>
              <th style={{ width: 90 }}>Container</th>
              <th style={{ width: 90 }}>Trace</th>
              <th style={{ width: 36 }}></th>
            </tr>
          </thead>
          <tbody>
            {filtered.map(log => (
              <tr key={log._id} className="log-row" style={{
                borderLeft: `3px solid ${LEVEL_COLORS[log.level] || 'transparent'}`
              }}>
                <td className="mono" style={{ color: 'var(--text-secondary)', whiteSpace: 'nowrap', fontSize: '0.75rem' }}>
                  {fmtTime(log.timestamp)}
                </td>
                <td style={{ fontWeight: 600, whiteSpace: 'nowrap', maxWidth: 160, overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {log.service || <span style={{ color: '#ef4444', fontStyle: 'italic' }}>missing</span>}
                </td>
                <td>{levelBadge(log.level)}</td>
                <td style={{ maxWidth: 340, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  {log.message || <span style={{ color: 'var(--text-secondary)', fontStyle: 'italic' }}>(empty)</span>}
                </td>
                <td className="mono" style={{ fontSize: '0.72rem', color: 'var(--text-secondary)', maxWidth: 90, overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {log.containerName || '—'}
                </td>
                <td className="mono" style={{ fontSize: '0.72rem', color: 'var(--text-secondary)' }}>
                  {log.traceId ? log.traceId.slice(0, 8) + '…' : '—'}
                </td>
                <td>
                  <button className="btn-icon" onClick={() => setSelectedLog(log)} title="Inspect">
                    <Eye size={14} />
                  </button>
                </td>
              </tr>
            ))}
            {filtered.length === 0 && (
              <tr><td colSpan={7} style={{ textAlign: 'center', padding: 40, color: 'var(--text-secondary)' }}>
                {logs.length === 0 ? 'Waiting for logs…' : 'No logs match current filters'}
              </td></tr>
            )}
          </tbody>
        </table>
      </div>

      {/* Log detail modal */}
      {selectedLog && (
        <div className="modal-overlay" onClick={() => setSelectedLog(null)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-header">
              <h3>Log Detail — <span style={{ color: LEVEL_COLORS[selectedLog.level] }}>{selectedLog.level}</span></h3>
              <button className="btn-icon" onClick={() => setSelectedLog(null)}><X size={18} /></button>
            </div>
            <div style={{ marginBottom: 12, display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              {selectedLog.service && <span className="service-chip">{selectedLog.service}</span>}
              {selectedLog.environment && <span className="service-chip">{selectedLog.environment}</span>}
              {selectedLog.host && <span className="service-chip">host: {selectedLog.host}</span>}
            </div>
            <pre className="code-block" style={{ maxHeight: 480, overflowY: 'auto' }}>
              {JSON.stringify(selectedLog, null, 2)}
            </pre>
          </div>
        </div>
      )}
    </div>
  );
}

// ─── Search Panel ─────────────────────────────────────────────────────────────
function SearchPanel() {
  const [filter, setFilter] = useState({});
  const [results, setResults] = useState(null);
  const [loading, setLoading] = useState(false);
  const [page, setPage] = useState(0);
  const [size] = useState(50);
  const [selectedLog, setSelectedLog] = useState(null);
  const [sortBy, setSortBy] = useState('timestamp');
  const [sortOrder, setSortOrder] = useState('desc');

  const runSearch = async (p = 0) => {
    setLoading(true);
    try {
      const qs = new URLSearchParams();
      if (filter.service)       qs.set('service', filter.service);
      if (filter.levels?.length) qs.set('levels', filter.levels.join(','));
      if (filter.q)             qs.set('q', filter.q);
      if (filter.environment)   qs.set('environment', filter.environment);
      if (filter.host)          qs.set('host', filter.host);
      if (filter.containerName) qs.set('containerName', filter.containerName);
      if (filter.traceId)       qs.set('traceId', filter.traceId);
      if (filter.from)          qs.set('from', filter.from);
      if (filter.to)            qs.set('to', filter.to);
      qs.set('sortBy', sortBy);
      qs.set('sortOrder', sortOrder);
      qs.set('page', p);
      qs.set('size', size);
      const data = await api(`${PROCESSOR_BASE}/logs?${qs}`);
      setResults(data);
      setPage(p);
    } catch (e) {
      alert('Search error: ' + e.message);
    } finally {
      setLoading(false);
    }
  };

  const totalPages = results ? Math.ceil(results.total / size) : 0;

  return (
    <div>
      <FilterBar value={filter} onChange={setFilter} onSearch={() => runSearch(0)} loading={loading} />

      {/* Sort controls */}
      <div style={{ display: 'flex', gap: 10, marginBottom: 16, alignItems: 'center' }}>
        <label className="input-label" style={{ margin: 0 }}>Sort by:</label>
        <select className="filter-input" value={sortBy} onChange={e => setSortBy(e.target.value)}>
          <option value="timestamp">Timestamp</option>
          <option value="level">Level</option>
          <option value="service">Service</option>
        </select>
        <select className="filter-input" value={sortOrder} onChange={e => setSortOrder(e.target.value)}>
          <option value="desc">Newest first</option>
          <option value="asc">Oldest first</option>
        </select>
      </div>

      {results && (
        <div>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12 }}>
            <p style={{ color: 'var(--text-secondary)' }}>
              <strong style={{ color: 'var(--text-primary)' }}>{results.total.toLocaleString()}</strong> results
            </p>
            {/* Level summary badges */}
            <div style={{ display: 'flex', gap: 8 }}>
              {['ERROR', 'WARN', 'INFO', 'DEBUG'].map(lvl => {
                const count = results.logs?.filter(l => l.level === lvl).length || 0;
                return count > 0 ? (
                  <span key={lvl} className={`badge badge-${lvl.toLowerCase()}`}>{lvl}: {count}</span>
                ) : null;
              })}
            </div>
          </div>

          <div className="table-container" style={{ maxHeight: 520, overflowY: 'auto' }}>
            <table className="log-table">
              <thead>
                <tr>
                  <th>Time</th><th>Service</th><th>Level</th><th>Message</th><th>Env</th><th>Host</th><th></th>
                </tr>
              </thead>
              <tbody>
                {results.logs?.map((log, i) => (
                  <tr key={i} className="log-row" style={{ borderLeft: `3px solid ${LEVEL_COLORS[log.level] || 'transparent'}` }}>
                    <td className="mono" style={{ color: 'var(--text-secondary)', fontSize: '0.75rem', whiteSpace: 'nowrap' }}>
                      {fmtTime(log.timestamp)}
                    </td>
                    <td style={{ fontWeight: 600, maxWidth: 150, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                      {log.service}
                    </td>
                    <td>{levelBadge(log.level)}</td>
                    <td style={{ maxWidth: 380, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                      {log.message}
                    </td>
                    <td style={{ color: 'var(--text-secondary)', fontSize: '0.8rem' }}>{log.environment || '—'}</td>
                    <td style={{ color: 'var(--text-secondary)', fontSize: '0.8rem' }}>{log.host || '—'}</td>
                    <td>
                      <button className="btn-icon" onClick={() => setSelectedLog(log)}><Eye size={13} /></button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Pagination */}
          {totalPages > 1 && (
            <div style={{ display: 'flex', justifyContent: 'center', gap: 8, marginTop: 16 }}>
              <button className="btn-small btn-accent" disabled={page === 0} onClick={() => runSearch(page - 1)}>
                ← Prev
              </button>
              <span style={{ color: 'var(--text-secondary)', padding: '4px 12px' }}>
                Page {page + 1} / {totalPages}
              </span>
              <button className="btn-small btn-accent" disabled={page >= totalPages - 1} onClick={() => runSearch(page + 1)}>
                Next →
              </button>
            </div>
          )}
        </div>
      )}

      {selectedLog && (
        <div className="modal-overlay" onClick={() => setSelectedLog(null)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-header">
              <h3>Log Detail</h3>
              <button className="btn-icon" onClick={() => setSelectedLog(null)}><X size={18} /></button>
            </div>
            <pre className="code-block" style={{ maxHeight: 480, overflowY: 'auto' }}>
              {JSON.stringify(selectedLog, null, 2)}
            </pre>
          </div>
        </div>
      )}
    </div>
  );
}

// ─── AI Chat Panel ────────────────────────────────────────────────────────────
function AiChatPanel() {
  const [messages, setMessages] = useState([
    { role: 'assistant', content: '👋 Hello! I\'m **LogPod AI**. Ask me anything about your logs — error causes, service health, anomaly analysis, or what to do next.' }
  ]);
  const [input, setInput] = useState('');
  const [opts, setOpts] = useState({ service: '', level: '', from: '', to: '' });
  const [loading, setLoading] = useState(false);
  const bottomRef = useRef(null);

  useEffect(() => { bottomRef.current?.scrollIntoView({ behavior: 'smooth' }); }, [messages]);

  const send = async () => {
    if (!input.trim() || loading) return;
    const question = input.trim();
    setInput('');
    setMessages(m => [...m, { role: 'user', content: question }]);
    setLoading(true);
    try {
      const data = await api(`${PROCESSOR_BASE}/ai/chat`, {
        method: 'POST',
        body: JSON.stringify({ question, ...opts })
      });
      setMessages(m => [...m, { role: 'assistant', content: data.answer }]);
    } catch (e) {
      setMessages(m => [...m, { role: 'assistant', content: '⚠️ Error: ' + e.message }]);
    } finally {
      setLoading(false);
    }
  };

  const QUICK = [
    'Why is my service throwing errors?',
    'What caused the last spike in errors?',
    'Which services have the most issues?',
    'Summarize the last 5 minutes',
    'What should I do about these errors?',
  ];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', height: 600 }}>
      <div style={{ display: 'flex', gap: 8, marginBottom: 12, flexWrap: 'wrap' }}>
        {[['service', 'Service filter'], ['level', 'Level filter'], ['from', 'From (ISO)'], ['to', 'To (ISO)']].map(([k, ph]) => (
          <input key={k} className="filter-input" placeholder={ph}
            value={opts[k]} onChange={e => setOpts(o => ({ ...o, [k]: e.target.value }))} />
        ))}
      </div>
      <div className="chat-messages">
        {messages.map((msg, i) => (
          <div key={i} className={`chat-msg chat-msg-${msg.role}`}>
            {msg.role === 'assistant' && <div className="chat-avatar"><Bot size={16} /></div>}
            <div className="chat-bubble"><MarkdownText text={msg.content} /></div>
          </div>
        ))}
        {loading && (
          <div className="chat-msg chat-msg-assistant">
            <div className="chat-avatar"><Bot size={16} /></div>
            <div className="chat-bubble"><span className="typing-dots">Analyzing logs…</span></div>
          </div>
        )}
        <div ref={bottomRef} />
      </div>
      {messages.length <= 1 && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 12 }}>
          {QUICK.map(q => (
            <button key={q} className="btn-chip" onClick={() => setInput(q)}>{q}</button>
          ))}
        </div>
      )}
      <div style={{ display: 'flex', gap: 8, marginTop: 'auto' }}>
        <input className="filter-input" style={{ flexGrow: 1 }}
          placeholder="Ask about your logs… (e.g. Why is payment-service crashing?)"
          value={input} onChange={e => setInput(e.target.value)}
          onKeyDown={e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } }} />
        <button className="btn-primary" onClick={send} disabled={loading || !input.trim()}>
          <Send size={16} />
        </button>
      </div>
    </div>
  );
}

function renderInline(text) {
  if (!text?.includes('**')) return text;
  const parts = text.split('**');
  return parts.map((part, j) => j % 2 === 1 ? <strong key={j}>{part}</strong> : part);
}

function MarkdownText({ text }) {
  if (!text) return null;
  const lines = text.split('\n');
  let inCode = false;
  const codeBuffer = [];
  const result = [];
  const flushCode = (key) => {
    if (codeBuffer.length > 0) {
      result.push(
        <pre key={`code-${key}`} className="code-block" style={{ margin: '8px 0', fontSize: '0.8rem' }}>
          {codeBuffer.join('\n')}
        </pre>
      );
      codeBuffer.length = 0;
    }
  };
  lines.forEach((line, i) => {
    if (line.startsWith('```')) {
      if (inCode) { flushCode(i); } 
      inCode = !inCode;
      return;
    }
    if (inCode) { codeBuffer.push(line); return; }
    if (line.startsWith('## '))   { result.push(<h3 key={i} style={{ color: 'var(--primary)', marginTop: 12 }}>{renderInline(line.slice(3))}</h3>); return; }
    if (line.startsWith('### '))  { result.push(<h4 key={i} style={{ color: 'var(--text-primary)', marginTop: 8 }}>{renderInline(line.slice(4))}</h4>); return; }
    if (line.startsWith('#### ')) { result.push(<h5 key={i} style={{ marginTop: 6 }}>{renderInline(line.slice(5))}</h5>); return; }
    if (line.startsWith('- ') || line.startsWith('* ')) { result.push(<li key={i} style={{ marginLeft: 20 }}>{renderInline(line.slice(2))}</li>); return; }
    if (/^\d+\.\s/.test(line)) { result.push(<li key={i} style={{ marginLeft: 20, listStyle: 'decimal' }}>{renderInline(line.replace(/^\d+\.\s/, ''))}</li>); return; }
    if (line.trim() === '') { result.push(<br key={i} />); return; }
    result.push(<span key={i} style={{ display: 'block' }}>{renderInline(line)}</span>);
  });
  return <div style={{ lineHeight: 1.7 }}>{result}</div>;
}

// ─── Reports Panel ────────────────────────────────────────────────────────────
function ReportsPanel() {
  const [reports, setReports] = useState([]);
  const [activeSchedules, setActiveSchedules] = useState([]);
  const [selectedInterval, setSelectedInterval] = useState(5);
  const [selectedReport, setSelectedReport] = useState(null);
  const [generating, setGenerating] = useState(false);

  const loadReports = useCallback(async () => {
    try {
      const [reps, scheds] = await Promise.all([
        api(`${PROCESSOR_BASE}/reports`),
        api(`${PROCESSOR_BASE}/reports/schedules`)
      ]);
      setReports(reps);
      setActiveSchedules(scheds);
    } catch {}
  }, []);

  useEffect(() => { loadReports(); }, [loadReports]);

  const generateNow = async () => {
    setGenerating(true);
    try {
      const rep = await api(`${PROCESSOR_BASE}/reports/generate?intervalMinutes=${selectedInterval}`, { method: 'POST' });
      setSelectedReport(rep);
      await loadReports();
    } catch (e) {
      alert('Error: ' + e.message);
    } finally {
      setGenerating(false);
    }
  };

  const toggleSchedule = async (interval) => {
    const isActive = activeSchedules.includes(interval);
    try {
      await api(`${PROCESSOR_BASE}/reports/schedule?intervalMinutes=${interval}`, { method: isActive ? 'DELETE' : 'POST' });
      await loadReports();
    } catch (e) {
      alert('Error: ' + e.message);
    }
  };

  return (
    <div>
      <div className="card" style={{ marginBottom: 24 }}>
        <h4 style={{ marginBottom: 16 }}>Generate Report</h4>
        <div style={{ display: 'flex', gap: 12, flexWrap: 'wrap', alignItems: 'center' }}>
          <div>
            <label className="input-label">Time Interval</label>
            <select className="filter-input" value={selectedInterval}
              onChange={e => setSelectedInterval(Number(e.target.value))}>
              {REPORT_INTERVALS.map(i => <option key={i} value={i}>{i} minute{i > 1 ? 's' : ''}</option>)}
            </select>
          </div>
          <div style={{ paddingTop: 20 }}>
            <button className="btn-primary" onClick={generateNow} disabled={generating}>
              {generating ? 'Generating…' : <><FileText size={16} /> Generate Now</>}
            </button>
          </div>
        </div>
        <div style={{ marginTop: 20 }}>
          <h4 style={{ marginBottom: 12, color: 'var(--text-secondary)', fontSize: '0.875rem' }}>Auto-Schedule Reports</h4>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {REPORT_INTERVALS.map(interval => {
              const active = activeSchedules.includes(interval);
              return (
                <button key={interval} className={`btn-schedule ${active ? 'active' : ''}`} onClick={() => toggleSchedule(interval)}>
                  {active ? <CheckCircle size={12} /> : <Clock size={12} />}
                  Every {interval}m
                </button>
              );
            })}
          </div>
        </div>
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: selectedReport ? '1fr 1.5fr' : '1fr', gap: 20 }}>
        <div>
          <h4 style={{ marginBottom: 12 }}>Recent Reports</h4>
          {reports.map(rep => (
            <div key={rep.id} className={`report-item ${selectedReport?.id === rep.id ? 'active' : ''}`} onClick={() => setSelectedReport(rep)}>
              <div style={{ display: 'flex', justifyContent: 'space-between' }}>
                <span style={{ fontWeight: 600 }}>{rep.intervalLabel} report</span>
                <span className="badge badge-info">{rep.logCount} logs</span>
              </div>
              <div style={{ fontSize: '0.8rem', color: 'var(--text-secondary)', marginTop: 4 }}>{fmtDateTime(rep.generatedAt)}</div>
              <div style={{ display: 'flex', gap: 8, marginTop: 4 }}>
                <span style={{ fontSize: '0.75rem', color: '#ef4444' }}>{rep.errorCount} errors</span>
                <span style={{ fontSize: '0.75rem', color: '#f59e0b' }}>{rep.warnCount} warns</span>
              </div>
            </div>
          ))}
          {reports.length === 0 && (
            <div style={{ color: 'var(--text-secondary)', textAlign: 'center', padding: 40 }}>No reports yet.</div>
          )}
        </div>
        {selectedReport && (
          <div className="card" style={{ maxHeight: 600, overflowY: 'auto' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 16 }}>
              <h4>Report: {selectedReport.intervalLabel}</h4>
              <button className="btn-icon" onClick={() => setSelectedReport(null)}><X size={16} /></button>
            </div>
            <p style={{ fontSize: '0.8rem', color: 'var(--text-secondary)', marginBottom: 12 }}>
              {fmtDateTime(selectedReport.generatedAt)}
            </p>
            <div className="markdown-report"><MarkdownText text={selectedReport.reportMarkdown} /></div>
          </div>
        )}
      </div>
    </div>
  );
}

// ─── Cluster Panel ────────────────────────────────────────────────────────────
function ClusterPanel() {
  const [snapshot, setSnapshot] = useState(null);
  const [question, setQuestion] = useState('');
  const [answer, setAnswer] = useState('');
  const [asking, setAsking] = useState(false);
  const [nsFilter, setNsFilter] = useState('');

  const load = useCallback(async () => {
    try { setSnapshot(await api(`${PROCESSOR_BASE}/cluster/snapshot`)); } catch {}
  }, []);

  useEffect(() => { load(); }, [load]);

  const askCluster = async () => {
    if (!question.trim()) return;
    setAsking(true);
    try {
      const data = await api(`${PROCESSOR_BASE}/cluster/ask`, { method: 'POST', body: JSON.stringify({ question }) });
      setAnswer(data.answer);
    } catch (e) { setAnswer('Error: ' + e.message); }
    finally { setAsking(false); }
  };

  if (!snapshot) return <div style={{ color: 'var(--text-secondary)', padding: 40 }}>Loading cluster data…</div>;

  const statusColor = { Running: '#10b981', Failed: '#ef4444', Pending: '#f59e0b', Unknown: '#6b7280' };
  const namespaces = [...new Set(snapshot.pods?.map(p => p.namespace).filter(Boolean))];
  const filteredPods = nsFilter ? snapshot.pods?.filter(p => p.namespace === nsFilter) : snapshot.pods;

  return (
    <div>
      <div className="stats-grid" style={{ marginBottom: 24 }}>
        <StatCard label="Total Pods" value={snapshot.totalPods} icon={Layers} color="#3b82f6" />
        <StatCard label="Running" value={snapshot.runningPods} icon={CheckCircle} color="#10b981" />
        <StatCard label="Failed" value={snapshot.failedPods} icon={AlertCircle} color="#ef4444" />
        <StatCard label="Pending" value={snapshot.pendingPods} icon={Clock} color="#f59e0b" />
      </div>

      <div className="card" style={{ marginBottom: 24 }}>
        <h4 style={{ marginBottom: 12 }}><Bot size={16} style={{ marginRight: 8 }} />Ask About Your Cluster</h4>
        <div style={{ display: 'flex', gap: 8 }}>
          <input className="filter-input" style={{ flexGrow: 1 }}
            placeholder="e.g. Which pods have the most restarts?"
            value={question} onChange={e => setQuestion(e.target.value)}
            onKeyDown={e => { if (e.key === 'Enter') askCluster(); }} />
          <button className="btn-primary" onClick={askCluster} disabled={asking}>
            {asking ? '…' : <Send size={16} />}
          </button>
        </div>
        {answer && (
          <div style={{ marginTop: 16, padding: 16, background: 'var(--bg-secondary)', borderRadius: 12 }}>
            <MarkdownText text={answer} />
          </div>
        )}
      </div>

      <div className="table-container">
        <div className="table-header">
          <h3>Pods ({filteredPods?.length ?? 0})</h3>
          <div style={{ display: 'flex', gap: 8 }}>
            {namespaces.length > 0 && (
              <select className="filter-input" value={nsFilter} onChange={e => setNsFilter(e.target.value)}>
                <option value="">All Namespaces</option>
                {namespaces.map(ns => <option key={ns} value={ns}>{ns}</option>)}
              </select>
            )}
            <button className="btn-small btn-accent" onClick={load}><RefreshCw size={14} /> Refresh</button>
          </div>
        </div>
        <table className="log-table">
          <thead>
            <tr><th>Pod</th><th>Namespace</th><th>Status</th><th>Containers</th><th>Restarts</th><th>Node IP</th><th>Ready</th></tr>
          </thead>
          <tbody>
            {filteredPods?.map((pod, i) => {
              const totalRestarts = pod.containers?.reduce((s, c) => s + c.restartCount, 0) || 0;
              const allReady = pod.containers?.every(c => c.ready);
              return (
                <tr key={i} className="log-row">
                  <td style={{ fontWeight: 600, fontFamily: 'monospace', fontSize: '0.78rem' }}>{pod.name}</td>
                  <td style={{ color: 'var(--text-secondary)' }}>{pod.namespace}</td>
                  <td>
                    <span className="badge" style={{ background: (statusColor[pod.status] || '#6b7280') + '22', color: statusColor[pod.status] || '#6b7280' }}>
                      {pod.status}
                    </span>
                  </td>
                  <td style={{ color: 'var(--text-secondary)', fontSize: '0.8rem' }}>
                    {pod.containers?.map(c => c.name).join(', ') || '—'}
                  </td>
                  <td style={{ color: totalRestarts > 5 ? '#ef4444' : totalRestarts > 0 ? '#f59e0b' : 'var(--text-secondary)', fontWeight: totalRestarts > 0 ? 700 : 400 }}>
                    {totalRestarts}
                  </td>
                  <td className="mono" style={{ fontSize: '0.75rem', color: 'var(--text-secondary)' }}>{pod.nodeName || '—'}</td>
                  <td>{allReady ? <CheckCircle size={16} color="#10b981" /> : <AlertCircle size={16} color="#ef4444" />}</td>
                </tr>
              );
            })}
            {(!filteredPods || filteredPods.length === 0) && (
              <tr><td colSpan={7} style={{ textAlign: 'center', padding: 40, color: 'var(--text-secondary)' }}>
                No pods discovered. Check K8s connectivity in application.yml.
              </td></tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}

// ─── Anomalies Panel ──────────────────────────────────────────────────────────
function AnomaliesPanel() {
  const [anomalies, setAnomalies] = useState([]);
  const [expanded, setExpanded] = useState(null);
  const [typeFilter, setTypeFilter] = useState('');

  const load = useCallback(async () => {
    try { setAnomalies(await api(`${PROCESSOR_BASE}/anomalies`)); } catch {}
  }, []);

  useEffect(() => { load(); const t = setInterval(load, 30_000); return () => clearInterval(t); }, [load]);

  const typeColor = {
    ERROR_SPIKE: '#ef4444', DEPENDENCY_FAILURE: '#f59e0b',
    HIGH_RESTART_COUNT: '#8b5cf6', LATENCY_SPIKE: '#3b82f6', QUIET_SERVICE: '#6b7280',
  };

  const types = [...new Set(anomalies.map(a => a.type))];
  const filtered = typeFilter ? anomalies.filter(a => a.type === typeFilter) : anomalies;

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 20, flexWrap: 'wrap', gap: 8 }}>
        <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
          <p style={{ color: 'var(--text-secondary)' }}>{filtered.length} anomalies</p>
          {types.length > 0 && (
            <select className="filter-input" value={typeFilter} onChange={e => setTypeFilter(e.target.value)}>
              <option value="">All Types</option>
              {types.map(t => <option key={t} value={t}>{t.replace(/_/g, ' ')}</option>)}
            </select>
          )}
        </div>
        <button className="btn-small btn-accent" onClick={load}><RefreshCw size={14} /> Refresh</button>
      </div>

      {filtered.length === 0 && (
        <div style={{ textAlign: 'center', padding: 80, color: 'var(--text-secondary)' }}>
          <CheckCircle size={48} color="#10b981" style={{ margin: '0 auto 16px', display: 'block' }} />
          <h3>No anomalies detected</h3>
          <p>Your services appear healthy. Detection runs every 60 seconds.</p>
        </div>
      )}

      {filtered.map((a, i) => (
        <div key={i} className="anomaly-card" style={{ borderLeft: `4px solid ${typeColor[a.type] || '#6b7280'}` }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start' }}>
            <div>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 6 }}>
                <span className="badge" style={{ background: (typeColor[a.type] || '#6b7280') + '22', color: typeColor[a.type] || '#6b7280' }}>
                  {a.type?.replace(/_/g, ' ')}
                </span>
                <span style={{ fontWeight: 700 }}>{a.service}</span>
              </div>
              <p style={{ color: 'var(--text-secondary)', fontSize: '0.875rem' }}>{a.description}</p>
              {a.affectedServices?.length > 1 && (
                <p style={{ fontSize: '0.8rem', marginTop: 4 }}>Affected: {a.affectedServices.join(' → ')}</p>
              )}
              <p style={{ fontSize: '0.75rem', color: 'var(--text-secondary)', marginTop: 4 }}>
                {fmtTime(a.detectedAt)} • {a.errorCount} errors • {a.errorRate?.toFixed(1)}/min
              </p>
            </div>
            <button className="btn-icon" onClick={() => setExpanded(expanded === i ? null : i)}>
              <ChevronDown size={16} style={{ transform: expanded === i ? 'rotate(180deg)' : 'none', transition: 'transform 0.2s' }} />
            </button>
          </div>
          {expanded === i && a.aiRootCause && (
            <div style={{ marginTop: 16, padding: 16, background: 'var(--bg-secondary)', borderRadius: 10 }}>
              <h5 style={{ color: 'var(--primary)', marginBottom: 8 }}>AI Root Cause Analysis</h5>
              <MarkdownText text={a.aiRootCause} />
            </div>
          )}
        </div>
      ))}
    </div>
  );
}

// ─── Analytics Panel ──────────────────────────────────────────────────────────
function AnalyticsPanel() {
  const [stats, setStats] = useState([]);
  const [services, setServices] = useState([]);
  const [volumeData, setVolumeData] = useState([]);
  const [volFilter, setVolFilter] = useState({ service: '', level: '' });

  const loadVolume = useCallback(async () => {
    try {
      const now = new Date();
      const from = new Date(now.getTime() - 60 * 60 * 1000).toISOString(); // last 1 hour
      const qs = new URLSearchParams({ from, to: now.toISOString() });
      if (volFilter.service) qs.set('service', volFilter.service);
      if (volFilter.level) qs.set('level', volFilter.level);
      const data = await api(`${PROCESSOR_BASE}/logs/volume?${qs}`);
      setVolumeData(data.map(d => ({ ...d, count: Number(d.count) })));
    } catch {}
  }, [volFilter]);

  useEffect(() => {
    Promise.all([
      api(`${PROCESSOR_BASE}/logs/stats`).catch(() => []),
      api(`${PROCESSOR_BASE}/logs/services`).catch(() => []),
    ]).then(([s, sv]) => { setStats(s); setServices(sv); });
    loadVolume();
  }, [loadVolume]);

  const pieData = stats.slice(0, 8).map(s => ({ name: s.service, value: Number(s.errorCount) }));
  const COLORS = ['#ef4444', '#f59e0b', '#3b82f6', '#10b981', '#8b5cf6', '#ec4899', '#06b6d4', '#84cc16'];

  return (
    <div>
      {/* Volume over time chart */}
      <div className="card" style={{ marginBottom: 24 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16, flexWrap: 'wrap', gap: 8 }}>
          <h4>Log Volume (Last Hour)</h4>
          <div style={{ display: 'flex', gap: 8 }}>
            <select className="filter-input" value={volFilter.service} onChange={e => setVolFilter(f => ({ ...f, service: e.target.value }))}>
              <option value="">All Services</option>
              {services.map(s => <option key={s} value={s}>{s}</option>)}
            </select>
            <select className="filter-input" value={volFilter.level} onChange={e => setVolFilter(f => ({ ...f, level: e.target.value }))}>
              <option value="">All Levels</option>
              {['ERROR', 'WARN', 'INFO', 'DEBUG'].map(l => <option key={l} value={l}>{l}</option>)}
            </select>
          </div>
        </div>
        <ResponsiveContainer width="100%" height={200}>
          <AreaChart data={volumeData}>
            <defs>
              <linearGradient id="volGradient" x1="0" y1="0" x2="0" y2="1">
                <stop offset="5%" stopColor="#3b82f6" stopOpacity={0.3} />
                <stop offset="95%" stopColor="#3b82f6" stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid strokeDasharray="3 3" stroke="var(--border)" />
            <XAxis dataKey="time" tick={{ fill: 'var(--text-secondary)', fontSize: 10 }}
              tickFormatter={t => { try { return new Date(t).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }); } catch { return t; } }} />
            <YAxis tick={{ fill: 'var(--text-secondary)', fontSize: 10 }} />
            <Tooltip contentStyle={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }}
              labelFormatter={t => { try { return new Date(t).toLocaleTimeString(); } catch { return t; } }} />
            <Area type="monotone" dataKey="count" stroke="#3b82f6" fill="url(#volGradient)" strokeWidth={2} dot={false} />
          </AreaChart>
        </ResponsiveContainer>
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 24 }}>
        <div className="card">
          <h4 style={{ marginBottom: 20 }}>Errors by Service</h4>
          <ResponsiveContainer width="100%" height={280}>
            <BarChart data={stats.slice(0, 10)} layout="vertical" margin={{ left: 20 }}>
              <CartesianGrid strokeDasharray="3 3" stroke="var(--border)" />
              <XAxis type="number" tick={{ fill: 'var(--text-secondary)', fontSize: 11 }} />
              <YAxis type="category" dataKey="service" tick={{ fill: 'var(--text-secondary)', fontSize: 10 }} width={110} />
              <Tooltip contentStyle={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }} />
              <Bar dataKey="errorCount" fill="#ef4444" radius={[0, 4, 4, 0]} />
            </BarChart>
          </ResponsiveContainer>
        </div>

        <div className="card">
          <h4 style={{ marginBottom: 20 }}>Error Distribution</h4>
          <ResponsiveContainer width="100%" height={280}>
            <PieChart>
              <Pie data={pieData} cx="50%" cy="50%" outerRadius={90} dataKey="value" nameKey="name"
                label={({ name, percent }) => `${name.slice(0, 12)} ${(percent * 100).toFixed(0)}%`}
                labelLine={false}>
                {pieData.map((_, i) => <Cell key={i} fill={COLORS[i % COLORS.length]} />)}
              </Pie>
              <Tooltip contentStyle={{ background: 'var(--bg-card)', border: '1px solid var(--border)' }} />
            </PieChart>
          </ResponsiveContainer>
        </div>
      </div>

      <div className="card" style={{ marginTop: 24 }}>
        <h4 style={{ marginBottom: 12 }}>Indexed Services ({services.length})</h4>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          {services.map(s => <span key={s} className="service-chip">{s}</span>)}
          {services.length === 0 && <span style={{ color: 'var(--text-secondary)' }}>No services indexed yet.</span>}
        </div>
      </div>
    </div>
  );
}

// ─── Settings Panel ────────────────────────────────────────────────────────────
function SettingsPanel() {
  const [copied, setCopied] = useState('');
  const copy = (text, key) => {
    navigator.clipboard.writeText(text);
    setCopied(key);
    setTimeout(() => setCopied(''), 2000);
  };

  const CODE_BLOCKS = [
    {
      title: '1. Send a single log (any HTTP client)',
      code: `curl -X POST http://localhost:8085/api/v1/logs \\
  -H "Content-Type: application/json" \\
  -d '{
    "service": "my-service",
    "level": "ERROR",
    "message": "Database connection failed",
    "environment": "production",
    "traceId": "abc-123"
  }'`
    },
    {
      title: '2. Batch logs',
      code: `curl -X POST http://localhost:8085/api/v1/logs/batch \\
  -H "Content-Type: application/json" \\
  -d '[
    {"service":"auth","level":"INFO","message":"User logged in"},
    {"service":"auth","level":"ERROR","message":"Token expired"}
  ]'`
    },
    {
      title: '3. Filter logs (new features)',
      code: `# Multi-level filter
GET /api/v1/logs?levels=ERROR,WARN

# Multi-service filter
GET /api/v1/logs?services=svc-a,svc-b

# Filter by host or environment
GET /api/v1/logs?host=node-1&environment=production

# Volume over time (for charts)
GET /api/v1/logs/volume?from=2026-05-16T00:00:00Z&to=2026-05-16T23:59:59Z

# Dynamic filter dropdown values
GET /api/v1/logs/values?field=environment
GET /api/v1/logs/values?field=host`
    },
    {
      title: '4. Fluent Bit for Kubernetes (DaemonSet)',
      code: `# fluent-bit-configmap.yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: fluent-bit-config
  namespace: kube-system
data:
  fluent-bit.conf: |
    [SERVICE]
        Flush        1
        Log_Level    info
    [INPUT]
        Name              tail
        Path              /var/log/containers/*.log
        Parser            docker
        Tag               kube.*
        Mem_Buf_Limit     5MB
    [FILTER]
        Name              kubernetes
        Match             kube.*
        Merge_Log         On
    [OUTPUT]
        Name        http
        Match       *
        Host        <LOGPOD_INGESTION_HOST>
        Port        8085
        URI         /api/v1/logs/batch
        Format      json_lines
        Header      Content-Type application/json`
    },
    {
      title: '5. Python',
      code: `import requests, datetime

def send_log(service, level, message, **extra):
    requests.post("http://localhost:8085/api/v1/logs", json={
        "service": service, "level": level, "message": message,
        "timestamp": datetime.datetime.utcnow().isoformat() + "Z",
        **extra
    })

send_log("ml-service", "ERROR", "Model inference failed",
         environment="production", traceId="xyz-456")`
    },
  ];

  return (
    <div>
      <div className="card" style={{ marginBottom: 24 }}>
        <h3 style={{ marginBottom: 8 }}>Integration Guide</h3>
        <p style={{ color: 'var(--text-secondary)' }}>
          LogPod accepts logs in any JSON format. The ingestion service normalizes everything before sending to Kafka.
        </p>
      </div>

      <div className="card" style={{ marginBottom: 24 }}>
        <h4 style={{ marginBottom: 12 }}>Endpoint Reference</h4>
        <table className="log-table">
          <thead><tr><th>Endpoint</th><th>Method</th><th>Description</th></tr></thead>
          <tbody>
            {[
              ['http://localhost:8085/api/v1/logs', 'POST', 'Single log ingestion'],
              ['http://localhost:8085/api/v1/logs/batch', 'POST', 'Batch log ingestion'],
              ['http://localhost:8086/api/v1/logs', 'GET', 'Search/filter logs (supports levels=, services=, host=, sortBy=)'],
              ['http://localhost:8086/api/v1/logs/values?field=X', 'GET', 'Unique values for a field (level, environment, host…)'],
              ['http://localhost:8086/api/v1/logs/volume', 'GET', 'Log count per minute (for charts)'],
              ['http://localhost:8086/api/v1/stream/logs', 'SSE', 'Live log stream'],
              ['http://localhost:8086/api/v1/ai/chat', 'POST', 'AI chat over logs'],
              ['http://localhost:8086/api/v1/reports/generate', 'POST', 'Generate AI report'],
              ['http://localhost:8086/api/v1/anomalies', 'GET', 'Detected anomalies'],
              ['http://localhost:8086/api/v1/cluster/snapshot', 'GET', 'K8s cluster state'],
            ].map(([ep, method, desc]) => (
              <tr key={ep} className="log-row">
                <td className="mono" style={{ fontSize: '0.77rem' }}>{ep}</td>
                <td><span className={`badge ${method === 'POST' ? 'badge-warn' : method === 'SSE' ? 'badge-error' : 'badge-info'}`}>{method}</span></td>
                <td style={{ color: 'var(--text-secondary)', fontSize: '0.82rem' }}>{desc}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {CODE_BLOCKS.map((block, i) => (
        <div key={i} className="card" style={{ marginBottom: 16 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 10 }}>
            <h4>{block.title}</h4>
            <button className="btn-small btn-accent" onClick={() => copy(block.code, i)}>
              {copied === i ? <><CheckCircle size={12} /> Copied!</> : <><Download size={12} /> Copy</>}
            </button>
          </div>
          <pre className="code-block">{block.code}</pre>
        </div>
      ))}
    </div>
  );
}

// ─── Dashboard Home ───────────────────────────────────────────────────────────
function DashboardHome() {
  const [liveStats, setLiveStats] = useState({ total: '—', errors: '—', services: '—', anomalies: '—' });

  useEffect(() => {
    const load = async () => {
      const [stats, services, anomalies] = await Promise.all([
        api(`${PROCESSOR_BASE}/logs/stats`).catch(() => []),
        api(`${PROCESSOR_BASE}/logs/services`).catch(() => []),
        api(`${PROCESSOR_BASE}/anomalies`).catch(() => []),
      ]);
      const totalErrors = stats.reduce((s, sv) => s + Number(sv.errorCount), 0);
      setLiveStats({ total: stats.length + ' svc', errors: totalErrors, services: services.length, anomalies: anomalies.length });
    };
    load();
    const t = setInterval(load, 15_000);
    return () => clearInterval(t);
  }, []);

  return (
    <div>
      <div className="stats-grid" style={{ marginBottom: 32 }}>
        <StatCard label="Active Services" value={liveStats.services} icon={Activity} color="#3b82f6" sub="From Elasticsearch" />
        <StatCard label="Total Errors" value={liveStats.errors} icon={AlertCircle} color="#ef4444" sub="All time" />
        <StatCard label="Anomalies" value={liveStats.anomalies} icon={Zap} color="#f59e0b" sub="Last 5 minutes" />
        <StatCard label="AI Powered" value="✓" icon={Bot} color="#10b981" sub="Claude Sonnet 4" />
      </div>

      <div className="card" style={{ marginBottom: 24 }}>
        <h3 style={{ marginBottom: 8 }}>Architecture Overview</h3>
        <p style={{ color: 'var(--text-secondary)', lineHeight: 1.8 }}>
          <strong>Your Service</strong> → <code>POST /api/v1/logs</code> →
          <strong> Ingestion (8085)</strong> → <strong>Kafka</strong> →
          <strong> Processor (8086)</strong> → <strong>Elasticsearch + MongoDB</strong>
        </p>
        <p style={{ color: 'var(--text-secondary)', marginTop: 8, lineHeight: 1.8 }}>
          Processor runs: <strong>SSE live stream</strong> · <strong>AI analysis (Claude)</strong> ·
          <strong> Anomaly detection</strong> · <strong>Scheduled reports</strong> · <strong>K8s discovery</strong>
        </p>
      </div>

      <AnalyticsPanel />
    </div>
  );
}

// ─── App Root ─────────────────────────────────────────────────────────────────
const NAV = [
  { id: 'dashboard', label: 'Dashboard',   icon: LayoutDashboard },
  { id: 'logs',      label: 'Live Logs',   icon: Terminal },
  { id: 'search',    label: 'Search',      icon: Search },
  { id: 'ai',        label: 'AI Chat',     icon: Bot },
  { id: 'reports',   label: 'Reports',     icon: FileText },
  { id: 'anomalies', label: 'Anomalies',   icon: Zap },
  { id: 'cluster',   label: 'K8s Cluster', icon: Server },
  { id: 'settings',  label: 'Integrate',   icon: Settings },
];

export default function App() {
  const [tab, setTab] = useState('dashboard');

  const PAGE_TITLES = {
    dashboard: ['Dashboard',       'Real-time observability & log intelligence'],
    logs:      ['Live Logs',       'Streaming logs from all your services'],
    search:    ['Search Logs',     'Query Elasticsearch with any combination of filters'],
    ai:        ['AI Chat',         'Natural language analysis powered by Claude'],
    reports:   ['Reports',         'AI-generated reports stored in MongoDB'],
    anomalies: ['Anomalies',       'Detected errors, spikes & correlation events'],
    cluster:   ['K8s Cluster',     'Auto-discovered pods, services & namespaces'],
    settings:  ['Integration Guide', 'How to connect your service to LogPod'],
  };

  const [title, subtitle] = PAGE_TITLES[tab];

  return (
    <div className="app-container">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-icon"><ShieldCheck size={20} color="white" /></div>
          <h2 className="brand-name">LogPod<span style={{ color: '#3b82f6' }}>.</span></h2>
        </div>
        <nav className="nav-links">
          {NAV.map(({ id, label, icon: Icon }) => (
            <button key={id} className={`nav-item ${tab === id ? 'active' : ''}`} onClick={() => setTab(id)}>
              <Icon size={18} /> {label}
            </button>
          ))}
        </nav>
      </aside>

      <main className="main-content">
        <header className="header">
          <div className="header-title">
            <h1>{title}</h1>
            <p>{subtitle}</p>
          </div>
          <div className="live-indicator"><div className="dot" /> Live</div>
        </header>

        {tab === 'dashboard'  && <DashboardHome />}
        {tab === 'logs'       && <LiveLogsPanel />}
        {tab === 'search'     && <SearchPanel />}
        {tab === 'ai'         && <AiChatPanel />}
        {tab === 'reports'    && <ReportsPanel />}
        {tab === 'anomalies'  && <AnomaliesPanel />}
        {tab === 'cluster'    && <ClusterPanel />}
        {tab === 'settings'   && <SettingsPanel />}
      </main>
    </div>
  );
}
