// Package finderlib is the Go core shared by the Android app.
//
// It scrapes MTProto proxies from Telegram channel web-preview pages,
// really tests them over MTProto (gotd/td MTProxy resolver + ping),
// keeps the working ones and reports the fastest few. There are no
// user-tunable search knobs: the Android UI passes only the channel
// list and an optional access proxy, and everything else (how many to
// want, the per-test timeout, how many tests run at once) is chosen
// here from the device itself so a slow phone or a slow link still
// finishes quickly instead of spinning forever.
//
// The public API is deliberately gomobile-friendly: exported functions
// take/return strings, ints, bools and slices of *Proxy. Progress and
// results are delivered through two callbacks (OnProgress / OnResult)
// so Kotlin can update the UI from the main thread.
//
// This is a function-based API (RunFinder instead of a Scanner type):
// gomobile supports bound methods on structs, but free functions are
// easier to call from Kotlin and to test.
package finderlib

import (
	"bufio"
	"context"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"html"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/gotd/td/session"
	"github.com/gotd/td/telegram"
	"github.com/gotd/td/telegram/dcs"
	"github.com/gotd/td/tg"
	"golang.org/x/net/proxy"
)

var defaultChannels = []string{"ProxyMTProto", "darkproxy", "webproxy"}

// Options controls one finder run.
type Options struct {
	// ChannelsCSV: comma separated channel names (without @). Empty = defaults.
	ChannelsCSV string
	// ProxyURL: access proxy for Telegram, e.g. socks5://127.0.0.1:1080
	// or http://127.0.0.1:8080. Empty = try a direct connection first;
	// when the direct try fails the caller is told it needs a proxy/VPN.
	ProxyURL string
}

// Auto-tuned search settings, chosen from the device at runtime.
// The numbers are caps the app applies on its own; the user cannot
// change them, and there is no ping cutoff — the fastest working
// proxies are reported, however slow the link is.
const (
	// wantWorking is how many working proxies to collect before stopping.
	wantWorking = 10
	// topReport is how many fastest proxies the app shows.
	topReport = 3
	// maxTested caps how many candidates are really tested, so a huge
	// channel list cannot keep the phone busy for minutes.
	maxTested = 90
	// testTimeout bounds one MTProto test.
	testTimeout = 6 * time.Second
)

func autoConcurrency() int {
	n := runtime.NumCPU()
	if n < 2 {
		n = 2
	}
	if n > 8 {
		n = 8
	}
	return n
}

// Proxy is one found/tested MTProto proxy (gomobile-friendly fields).
type Proxy struct {
	Server  string
	Port    string
	Secret  string
	Channel string
	Link    string
	PingMs  float64
}

// Callbacks receives progress lines and the final result.
// Implement from Kotlin as an object implementing finderlib.Callbacks.
type Callbacks interface {
	OnProgress(line string)
	OnResult(res *Result)
	OnError(message string)
}

// Result is the outcome of a finder run.
type Result struct {
	Working []*Proxy
	Top     []*Proxy
	Checked int
	Scanned int
	// NeedsProxy is true when no channel could be read and no access
	// proxy/VPN was in use — the UI should tell the user that running
	// the app needs a proxy or a VPN.
	NeedsProxy bool
	// Message is a ready-to-show Persian explanation (also set on error).
	Message string
}

type candidate struct {
	Server, Port, Secret, Channel, Link string
}

type testResult struct {
	Candidate candidate
	Ping      time.Duration
	PingMs    float64
	OK        bool
	Err       string
}

// ---------- public entry points ----------

// RunFinder runs the full pipeline: scrape channels, test candidates
// over real MTProto, filter by latency, rank, and report via cb.
// Returns a *Result as well (same object passed to cb.OnResult), or a
// *Result with NeedsProxy/Message set (and cb.OnError called) when no
// channel could be read.
func RunFinder(opts *Options, cb Callbacks) *Result {
	if opts == nil {
		opts = &Options{}
	}
	ctx := context.Background()
	proxyStr := effectiveProxy(opts)

	var chans []string
	if strings.TrimSpace(opts.ChannelsCSV) != "" {
		for _, s := range strings.Split(opts.ChannelsCSV, ",") {
			s = strings.TrimSpace(s)
			s = strings.TrimPrefix(s, "@")
			s = strings.TrimPrefix(s, "https://t.me/")
			s = strings.TrimPrefix(s, "http://t.me/")
			s = strings.TrimPrefix(s, "t.me/")
			s = strings.TrimSuffix(s, "/")
			if s != "" {
				chans = append(chans, s)
			}
		}
	}
	if len(chans) == 0 {
		chans = defaultChannels
	}

	progress := func(format string, args ...any) {
		if cb != nil {
			cb.OnProgress(fmt.Sprintf(format, args...))
		}
	}

	if proxyStr != "" {
		progress("🌐 پروکسی دسترسی: %s", proxyStr)
	}

	cands, fetchErrs := scrape(ctx, chans, proxyStr, progress)
	if len(cands) > maxTested {
		cands = cands[:maxTested]
	}
	if len(cands) == 0 {
		msg := noChannelsMessage(chans, fetchErrs, proxyStr)
		res := &Result{NeedsProxy: proxyStr == "", Scanned: 0, Checked: 0, Message: msg}
		if cb != nil {
			cb.OnProgress(msg)
			cb.OnError(msg)
		}
		return res
	}

	dial := dialerFor(proxyStr)
	working, checked := testAll(ctx, cands, dial, testTimeout, autoConcurrency(), wantWorking, progress)

	sort.Slice(working, func(i, j int) bool { return working[i].Ping < working[j].Ping })
	topN := topReport
	if topN > len(working) {
		topN = len(working)
	}
	toProxy := func(rs []testResult) []*Proxy {
		out := []*Proxy{}
		for _, r := range rs {
			out = append(out, &Proxy{
				Server: r.Candidate.Server, Port: r.Candidate.Port,
				Secret: r.Candidate.Secret, Channel: r.Candidate.Channel,
				Link: r.Candidate.Link, PingMs: r.PingMs,
			})
		}
		return out
	}
	res := &Result{
		Working: toProxy(working),
		Top:     toProxy(working[:topN]),
		Checked: checked,
		Scanned: len(cands),
	}
	if cb != nil {
		cb.OnResult(res)
	}
	return res
}

// CheckLink tests a single proxy link over real MTProto.
// Returns milliseconds as a float string via out params is awkward in
// gomobile; instead it calls cb.OnProgress with a human line and
// returns the ping (<=0 and message on failure via cb.OnError).
// PingMs <= 0 means the proxy did not work.
func CheckLink(link string, proxyURL string) float64 {
	timeoutSec := int(testTimeout/time.Second) + 2
	c, err := parseManualLink(link)
	if err != nil {
		return -1
	}
	proxyStr := ""
	if proxyURL != "" {
		proxyStr = proxyURL
	} else {
		proxyStr = effectiveProxy(&Options{})
	}
	r := testCandidate(context.Background(), c, dialerFor(proxyStr), time.Duration(timeoutSec)*time.Second)
	if !r.OK {
		return -1
	}
	return r.PingMs
}

// ParseLinks parses "server:port:secret" style or full t.me links into
// Proxy objects (without testing). Handy for the manual-entry UI.
func ParseLinks(text string) []*Proxy {
	var out []*Proxy
	seen := map[string]bool{}
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		c, err := parseManualLink(line)
		if err != nil {
			continue
		}
		key := strings.ToLower(c.Server) + ":" + c.Port + ":" + c.Secret
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, &Proxy{Server: c.Server, Port: c.Port, Secret: c.Secret, Link: c.Link})
	}
	return out
}

// TestLinks tests a list of manual links (one per line) and reports
// the working ones via Result. Used by the manual-input UI.
func TestLinks(text string, cb Callbacks) *Result {
	list := ParseLinks(text)
	var cands []candidate
	for _, p := range list {
		cands = append(cands, candidate{Server: p.Server, Port: p.Port, Secret: p.Secret, Link: p.Link})
	}
	progress := func(format string, args ...any) {
		if cb != nil {
			cb.OnProgress(fmt.Sprintf(format, args...))
		}
	}
	dial := dialerFor(effectiveProxy(&Options{}))
	working, checked := testAll(context.Background(), cands, dial, testTimeout, autoConcurrency(), 0, progress)
	sort.Slice(working, func(i, j int) bool { return working[i].Ping < working[j].Ping })
	toProxy := func(rs []testResult) []*Proxy {
		out := []*Proxy{}
		for _, r := range rs {
			out = append(out, &Proxy{Server: r.Candidate.Server, Port: r.Candidate.Port, Secret: r.Candidate.Secret, Channel: r.Candidate.Channel, Link: r.Candidate.Link, PingMs: r.PingMs})
		}
		return out
	}
	res := &Result{Working: toProxy(working), Top: toProxy(working), Checked: checked, Scanned: len(cands)}
	if cb != nil {
		cb.OnResult(res)
	}
	return res
}

// ---------- secret decoding ----------

func decodeSecret(s string) ([]byte, error) {
	s = strings.TrimSpace(s)
	isHex := len(s) >= 32 && len(s)%2 == 0
	if isHex {
		for _, r := range s {
			if !('0' <= r && r <= '9' || 'a' <= r && r <= 'f' || 'A' <= r && r <= 'F') {
				isHex = false
				break
			}
		}
	}
	if isHex {
		if b, err := hex.DecodeString(s); err == nil && len(b) >= 16 {
			return b, nil
		}
	}
	for _, enc := range []*base64.Encoding{
		base64.RawURLEncoding, base64.URLEncoding,
		base64.RawStdEncoding, base64.StdEncoding,
	} {
		if b, err := enc.DecodeString(s); err == nil && len(b) >= 16 {
			return b, nil
		}
		padded := s
		for len(padded)%4 != 0 {
			padded += "="
		}
		if b, err := enc.DecodeString(padded); err == nil && len(b) >= 16 {
			return b, nil
		}
	}
	if b, err := hex.DecodeString(s); err == nil && len(b) >= 16 {
		return b, nil
	}
	return nil, fmt.Errorf("cannot decode secret %q", s[:minInt(len(s), 24)]+"…")
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}

// ---------- access proxy (socks5 / http CONNECT) ----------

func effectiveProxy(opts *Options) string {
	if opts == nil {
		opts = &Options{}
	}
	if opts.ProxyURL != "" {
		return opts.ProxyURL
	}
	// On Android there is usually no ALL_PROXY; a system VPN routes the
	// direct connection for us, so empty simply means "try direct".
	return ""
}

func socksDialer(u *url.URL) (proxy.Dialer, error) {
	var auth *proxy.Auth
	if u.User != nil {
		pw, _ := u.User.Password()
		auth = &proxy.Auth{User: u.User.Username(), Password: pw}
	}
	return proxy.SOCKS5("tcp", u.Host, auth, proxy.Direct)
}

func dialViaSocks(ctx context.Context, u *url.URL, network, addr string) (net.Conn, error) {
	d, err := socksDialer(u)
	if err != nil {
		return nil, err
	}
	if cd, ok := d.(proxy.ContextDialer); ok {
		return cd.DialContext(ctx, network, addr)
	}
	type res struct {
		c   net.Conn
		err error
	}
	ch := make(chan res, 1)
	go func() {
		c, err := d.Dial(network, addr)
		ch <- res{c, err}
	}()
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case r := <-ch:
		return r.c, r.err
	}
}

type bufferedConn struct {
	net.Conn
	r io.Reader
}

func (c *bufferedConn) Read(p []byte) (int, error) { return c.r.Read(p) }

func dialViaHTTPConnect(ctx context.Context, u *url.URL, network, addr string) (net.Conn, error) {
	proxyAddr := u.Host
	if !strings.Contains(proxyAddr, ":") {
		if strings.EqualFold(u.Scheme, "https") {
			proxyAddr += ":443"
		} else {
			proxyAddr += ":80"
		}
	}
	var d net.Dialer
	raw, err := d.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, err
	}
	if strings.EqualFold(u.Scheme, "https") {
		host := strings.Split(proxyAddr, ":")[0]
		tlsConn := tls.Client(raw, &tls.Config{ServerName: host})
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			raw.Close()
			return nil, err
		}
		raw = tlsConn
	}
	req := fmt.Sprintf("CONNECT %s HTTP/1.1\r\nHost: %s\r\n", addr, addr)
	if u.User != nil {
		pw, _ := u.User.Password()
		cred := base64.StdEncoding.EncodeToString([]byte(u.User.Username() + ":" + pw))
		req += "Proxy-Authorization: Basic " + cred + "\r\n"
	}
	req += "\r\n"
	if dl, ok := ctx.Deadline(); ok {
		raw.SetDeadline(dl)
		defer raw.SetDeadline(time.Time{})
	}
	if _, err := io.WriteString(raw, req); err != nil {
		raw.Close()
		return nil, err
	}
	br := bufio.NewReader(raw)
	resp, err := http.ReadResponse(br, nil)
	if err != nil {
		raw.Close()
		return nil, err
	}
	if resp.StatusCode != http.StatusOK {
		raw.Close()
		return nil, fmt.Errorf("proxy CONNECT %s: %s", addr, resp.Status)
	}
	if br.Buffered() > 0 {
		return &bufferedConn{Conn: raw, r: br}, nil
	}
	return raw, nil
}

func dialerFor(proxyStr string) dcs.DialFunc {
	direct := func(ctx context.Context, network, addr string) (net.Conn, error) {
		var d net.Dialer
		return d.DialContext(ctx, network, addr)
	}
	if proxyStr == "" {
		return direct
	}
	u, err := url.Parse(proxyStr)
	if err != nil || u.Host == "" {
		return direct
	}
	switch strings.ToLower(u.Scheme) {
	case "socks5", "socks5h", "socks":
		return func(ctx context.Context, network, addr string) (net.Conn, error) {
			return dialViaSocks(ctx, u, network, addr)
		}
	case "http", "https":
		return func(ctx context.Context, network, addr string) (net.Conn, error) {
			return dialViaHTTPConnect(ctx, u, network, addr)
		}
	default:
		return direct
	}
}

func httpClientFor(proxyStr string) *http.Client {
	tr := &http.Transport{TLSHandshakeTimeout: 10 * time.Second}
	if proxyStr != "" {
		if u, err := url.Parse(proxyStr); err == nil && u.Host != "" {
			switch strings.ToLower(u.Scheme) {
			case "socks5", "socks5h", "socks":
				su := u
				tr.DialContext = func(ctx context.Context, network, addr string) (net.Conn, error) {
					return dialViaSocks(ctx, su, network, addr)
				}
				tr.Proxy = nil
			case "http", "https":
				tr.Proxy = http.ProxyURL(u)
			}
		}
	} else {
		tr.Proxy = nil
	}
	return &http.Client{Transport: tr, Timeout: 25 * time.Second}
}

// ---------- scraping ----------

var proxyRe = regexp.MustCompile(`proxy\?server=([^&"'\s<>]+)&port=(\d+)&secret=([A-Za-z0-9_\-=]+)`)

func parseLinks(body, channel string) []candidate {
	body = html.UnescapeString(body)
	var out []candidate
	seen := map[string]bool{}
	for _, m := range proxyRe.FindAllStringSubmatch(body, -1) {
		server, port, secret := m[1], m[2], m[3]
		key := strings.ToLower(server) + ":" + port + ":" + secret
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, candidate{
			Server: server, Port: port, Secret: secret, Channel: channel,
			Link: fmt.Sprintf("https://t.me/proxy?server=%s&port=%s&secret=%s", server, port, secret),
		})
	}
	return out
}

func fetchChannel(ctx context.Context, client *http.Client, channel string) ([]candidate, error) {
	u := "https://t.me/s/" + url.PathEscape(channel)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("fetch %s: HTTP %d", u, resp.StatusCode)
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil, err
	}
	return parseLinks(string(b), channel), nil
}

type channelFetchError struct {
	Channel string
	Err     error
}

func scrape(ctx context.Context, channels []string, proxyStr string, progress func(string, ...any)) ([]candidate, []channelFetchError) {
	clients := []*http.Client{httpClientFor(proxyStr)}
	if proxyStr != "" {
		clients = append(clients, httpClientFor(""))
	}
	perChannel := make([][]candidate, 0, len(channels))
	var fetchErrs []channelFetchError
	for _, chName := range channels {
		var cands []candidate
		var lastErr error
		for _, cl := range clients {
			cands, lastErr = fetchChannel(ctx, cl, chName)
			if lastErr == nil && len(cands) > 0 {
				break
			}
		}
		if lastErr != nil {
			progress("⚠ کانال @%s خوانده نشد: %v", chName, lastErr)
			fetchErrs = append(fetchErrs, channelFetchError{Channel: chName, Err: lastErr})
			perChannel = append(perChannel, nil)
			continue
		}
		progress("✓ @%s: %d پروکسی پیدا شد", chName, len(cands))
		perChannel = append(perChannel, cands)
	}
	seen := map[string]bool{}
	var merged []candidate
	maxLen := 0
	for _, l := range perChannel {
		if len(l) > maxLen {
			maxLen = len(l)
		}
	}
	for i := 0; i < maxLen; i++ {
		for _, l := range perChannel {
			if i < len(l) {
				c := l[i]
				key := strings.ToLower(c.Server) + ":" + c.Port + ":" + c.Secret
				if !seen[key] {
					seen[key] = true
					merged = append(merged, c)
				}
			}
		}
	}
	progress("مجموع پروکسی‌های یکتا: %d", len(merged))
	return merged, fetchErrs
}

func noChannelsMessage(channels []string, errs []channelFetchError, proxyStr string) string {
	var sb strings.Builder
	sb.WriteString("✗ به هیچ‌کدام از کانال‌های تلگرام دسترسی پیدا نشد:\n")
	for _, e := range errs {
		sb.WriteString(fmt.Sprintf("    @%s  (https://t.me/s/%s): %v\n", e.Channel, e.Channel, e.Err))
	}
	sb.WriteString("\n")
	if proxyStr != "" {
		sb.WriteString("⚠ پروکسی دسترسی تنظیم شده بود (" + proxyStr + ")، اما کانال‌ها از طریق آن خوانده نشدند.\n")
		sb.WriteString("از روشن و سالم بودن پروکسی مطمئن شوید، یا آن را عوض کنید:\n")
		sb.WriteString("    socks5://127.0.0.1:1080\n    http://127.0.0.1:8080\n")
		return sb.String()
	}
	sb.WriteString("⚠ اجرای این برنامه نیاز به پروکسی یا VPN دارد.\n")
	sb.WriteString("تلگرام در شبکهٔ شما فیلتر است و بدون پروکسی یا VPN امکان خواندن کانال‌ها\n")
	sb.WriteString("(t.me) و پیدا کردن پروکسی‌های MTProto وجود ندارد؛ هیچ پروکسی‌ای داده نشده بود.\n")
	sb.WriteString("\nراه‌حل — یکی از این دو کار را انجام دهید:\n")
	sb.WriteString("  ۱) یک VPN روشن کنید و برنامه را دوباره اجرا کنید.\n")
	sb.WriteString("  ۲) یا یک پروکسی دسترسی (SOCKS5 یا HTTP) در تنظیمات برنامه وارد کنید.\n")
	return sb.String()
}

func parseManualLink(s string) (candidate, error) {
	s = html.UnescapeString(strings.TrimSpace(s))
	s = strings.TrimPrefix(s, "https://")
	s = strings.TrimPrefix(s, "http://")
	s = strings.TrimPrefix(s, "tg://")
	if idx := strings.Index(s, "proxy?"); idx >= 0 {
		s = s[idx:]
	}
	q, err := url.Parse(s)
	if err != nil {
		return candidate{}, err
	}
	v := q.Query()
	c := candidate{Server: v.Get("server"), Port: v.Get("port"), Secret: v.Get("secret")}
	if c.Server == "" || c.Port == "" || c.Secret == "" {
		if m := proxyRe.FindStringSubmatch(s); m != nil {
			c.Server, c.Port, c.Secret = m[1], m[2], m[3]
		}
	}
	if c.Server == "" || c.Port == "" || c.Secret == "" {
		// also accept server:port:secret
		parts := strings.Split(s, ":")
		if len(parts) == 3 && parts[0] != "" && parts[1] != "" && parts[2] != "" {
			if _, err := fmt.Sscanf(parts[1], "%d", new(int)); err == nil {
				c.Server, c.Port, c.Secret = parts[0], parts[1], parts[2]
			}
		}
	}
	if c.Server == "" || c.Port == "" || c.Secret == "" {
		return candidate{}, fmt.Errorf("link must contain server, port and secret: %s", s)
	}
	c.Link = fmt.Sprintf("https://t.me/proxy?server=%s&port=%s&secret=%s", c.Server, c.Port, c.Secret)
	return c, nil
}

// ---------- MTProto test ----------

func tcpReachable(c candidate, dial dcs.DialFunc, timeout time.Duration) bool {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	conn, err := dial(ctx, "tcp", net.JoinHostPort(c.Server, c.Port))
	if err != nil {
		return false
	}
	conn.Close()
	return true
}

func testCandidate(ctx context.Context, c candidate, dial dcs.DialFunc, timeout time.Duration) testResult {
	r := testResult{Candidate: c}
	secret, err := decodeSecret(c.Secret)
	if err != nil {
		r.Err = err.Error()
		return r
	}
	if !tcpReachable(c, dial, minDur(timeout, 4*time.Second)) {
		r.Err = "tcp unreachable"
		return r
	}
	addr := net.JoinHostPort(c.Server, c.Port)
	resolver, err := dcs.MTProxy(addr, secret, dcs.MTProxyOptions{Dial: dial})
	if err != nil {
		r.Err = err.Error()
		return r
	}
	tctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	client := telegram.NewClient(telegram.TestAppID, telegram.TestAppHash, telegram.Options{
		Resolver:        resolver,
		SessionStorage:  &session.StorageMemory{},
		NoUpdates:       true,
		DialTimeout:     minDur(timeout, 6*time.Second),
		ExchangeTimeout: minDur(timeout, 6*time.Second),
	})
	var best time.Duration
	err = client.Run(tctx, func(pctx context.Context) error {
		if _, err := tg.NewClient(client).HelpGetConfig(pctx); err != nil {
			return err
		}
		for i := 0; i < 2; i++ {
			t0 := time.Now()
			if err := client.Ping(pctx); err != nil {
				return err
			}
			d := time.Since(t0)
			if best == 0 || d < best {
				best = d
			}
		}
		return nil
	})
	if err != nil {
		r.Err = truncate(err.Error(), 160)
		return r
	}
	if best <= 0 {
		r.Err = "ping returned no measurement"
		return r
	}
	r.OK = true
	r.Ping = best
	r.PingMs = float64(best.Microseconds()) / 1000.0
	return r
}

func truncate(s string, n int) string {
	if len(s) > n {
		return s[:n] + "…"
	}
	return s
}

func minDur(a, b time.Duration) time.Duration {
	if a < b {
		return a
	}
	return b
}

// testAll tests candidates in parallel and returns the working ones
// (there is no latency cutoff — every working proxy is kept and the
// caller reports the fastest). want > 0 stops early once that many
// working proxies are collected; want == 0 tests everything.
func testAll(ctx context.Context, cands []candidate, dial dcs.DialFunc, timeout time.Duration, conc, want int, progress func(string, ...any)) ([]testResult, int) {
	if conc < 1 {
		conc = 1
	}
	cctx, cancel := context.WithCancel(ctx)
	defer cancel()
	jobs := make(chan candidate)
	results := make(chan testResult, 64)
	var wg sync.WaitGroup
	for i := 0; i < conc; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for c := range jobs {
				if cctx.Err() != nil {
					return
				}
				results <- testCandidate(cctx, c, dial, timeout)
			}
		}()
	}
	go func() {
		defer func() {
			time.Sleep(50 * time.Millisecond)
			close(jobs)
		}()
		for _, c := range cands {
			select {
			case <-cctx.Done():
				return
			case jobs <- c:
			}
		}
	}()
	go func() {
		wg.Wait()
		close(results)
	}()

	var working []testResult
	checked := 0
	for r := range results {
		checked++
		if !r.OK && cctx.Err() != nil {
			break
		}
		if r.OK {
			progress("✓ %s  ping=%.1fms  @%s", r.Candidate.Link, r.PingMs, r.Candidate.Channel)
			working = append(working, r)
			if want > 0 && len(working) >= want {
				progress("✓ %d پروکسی کارکرد جمع شد؛ توقف", want)
				cancel()
			}
		}
		if checked%20 == 0 {
			progress("… %d تست شد، %d کارکرد پیدا شد", checked, len(working))
		}
	}
	return working, checked
}

// ---------- JSON export (gomobile-friendly string) ----------

// ResultJSON marshals a Result to JSON for display/sharing in Kotlin.
func ResultJSON(res *Result) string {
	if res == nil {
		return "{}"
	}
	type view struct {
		Server  string  `json:"server"`
		Port    string  `json:"port"`
		Secret  string  `json:"secret"`
		Channel string  `json:"channel,omitempty"`
		PingMs  float64 `json:"ping_ms"`
		Link    string  `json:"link"`
	}
	type out struct {
		Working    []view `json:"working"`
		Top        []view `json:"top"`
		Checked    int    `json:"checked"`
		Scanned    int    `json:"scanned"`
		NeedsProxy bool   `json:"needs_proxy"`
		Message    string `json:"message,omitempty"`
	}
	conv := func(ps []*Proxy) []view {
		v := []view{}
		for _, p := range ps {
			v = append(v, view{Server: p.Server, Port: p.Port, Secret: p.Secret, Channel: p.Channel, PingMs: p.PingMs, Link: p.Link})
		}
		return v
	}
	b, _ := json.Marshal(out{Working: conv(res.Working), Top: conv(res.Top), Checked: res.Checked, Scanned: res.Scanned, NeedsProxy: res.NeedsProxy, Message: res.Message})
	return string(b)
}
