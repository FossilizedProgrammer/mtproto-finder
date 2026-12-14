package finderlib

import "testing"

type testCB struct{ lines []string }

func (c *testCB) OnProgress(s string) { c.lines = append(c.lines, s) }
func (c *testCB) OnResult(r *Result)  { c.lines = append(c.lines, "RESULT") }
func (c *testCB) OnError(m string)    { c.lines = append(c.lines, "ERROR") }

func TestParseManualLinkVariants(t *testing.T) {
	cases := []string{
		"https://t.me/proxy?server=1.2.3.4&port=8443&secret=EERighJJvXrFGRMCIMJdCQ",
		"t.me/proxy?server=host.example&port=443&secret=eeNEgYdJvXrFGRMCIMJdCQ",
	}
	for _, tc := range cases {
		c, err := parseManualLink(tc)
		if err != nil || c.Server == "" || c.Secret == "" {
			t.Fatalf("parse %q: %+v err=%v", tc, c, err)
		}
	}
}

func TestDecodeSecrets(t *testing.T) {
	for _, s := range []string{
		"EERighJJvXrFGRMCIMJdCQ",
		"eeNEgYdJvXrFGRMCIMJdCQ",
		"eee9a4f23b1d768c04a8d7f39120ca5b6e626973636f7474692e79656b74616e65742e636f6d",
		"dd344818749bd7ac519130220c25d09000",
	} {
		b, err := decodeSecret(s)
		if err != nil || len(b) < 16 {
			t.Fatalf("decode %q -> %v %v", s, b, err)
		}
	}
}

func TestNoProxyMessage(t *testing.T) {
	m := noChannelsMessage([]string{"a"}, []channelFetchError{{Channel: "ProxyMTProto", Err: errTest()}}, "")
	if m == "" {
		t.Fatal("empty message")
	}
}

type terr string

func (e terr) Error() string { return string(e) }
func errTest() error         { return terr("timeout") }
