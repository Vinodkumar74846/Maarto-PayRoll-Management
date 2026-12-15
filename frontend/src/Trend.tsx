import { AreaChart, Area, XAxis, YAxis, Tooltip, ResponsiveContainer, CartesianGrid } from "recharts";
import { money, type Row } from "./Editor";

export default function Trend({ trend }: { trend: Row[] }) {
  return (
    <section className="panel trend">
      <div className="bar">
        <h3>Payroll trend</h3>
        <span>
          <i className="bi bi-circle-fill" /> Net pay
        </span>
      </div>
      <ResponsiveContainer width="100%" height={216}>
        <AreaChart data={trend} margin={{ left: 5, right: 20, top: 14 }}>
          <defs>
            <linearGradient id="fill" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="#ff712e" stopOpacity=".32" />
              <stop offset="100%" stopColor="#ff712e" stopOpacity=".01" />
            </linearGradient>
          </defs>
          <CartesianGrid vertical={false} strokeDasharray="4 5" />
          <XAxis
            dataKey="period"
            axisLine={false}
            tickLine={false}
            tickFormatter={(v) => new Date(v + "-01").toLocaleString("en", { month: "short" })}
          />
          <YAxis
            axisLine={false}
            tickLine={false}
            tickFormatter={(v) => "₹" + Intl.NumberFormat("en-IN", { notation: "compact" }).format(v)}
          />
          <Tooltip formatter={(v) => money(Number(v))} />
          <Area
            isAnimationActive={false}
            dataKey="net"
            name="Net pay"
            stroke="#f56720"
            fill="url(#fill)"
            strokeWidth={3}
            type="monotone"
            dot={{ r: 4, fill: "#fff", strokeWidth: 2 }}
          />
        </AreaChart>
      </ResponsiveContainer>
    </section>
  );
}
