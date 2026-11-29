#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
serve.py — 开发用静态服务器（IPv6 dual-stack，禁 HTTP 缓存）。

- 监听 ::（IPv6 双栈，同时接受 IPv4/IPv6）
- 每次响应发 Cache-Control: no-store，浏览器不做启发式缓存，
  开发时改 dist/main.js / style.css 后刷新即最新（避免旧资源缓存）。

用法：python3 tools/serve.py   （由 `npm run serve` 调用）
"""
import os
import socket
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))


class Handler(SimpleHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
        self.send_header("Pragma", "no-cache")
        self.send_header("Expires", "0")
        super().end_headers()

    def log_message(self, fmt, *args):  # 打印请求（诊断真机加载）
        import time
        print(f"[{time.strftime('%H:%M:%S')}] {self.client_address[0]} {fmt % args}")


class Server(ThreadingHTTPServer):
    address_family = socket.AF_INET6

    def server_bind(self):
        # IPv6 双栈：同时接受 IPv4-mapped 连接
        self.socket.setsockopt(socket.IPPROTO_IPV6, socket.IPV6_V6ONLY, 0)
        super().server_bind()


if __name__ == "__main__":
    print("lattice-web dev server: http://localhost:8123/ (no-store, IPv6 dual-stack)")
    Server(("::", 8123), Handler).serve_forever()
