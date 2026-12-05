const http = require('http');
const fs = require('fs');
const path = require('path');

const WWW = path.join(__dirname, 'www');

const routes = {
  '/': 'preview.html',
  '/app': path.join(WWW, 'index.html'),
  '/app/': path.join(WWW, 'index.html'),
  '/index.html': path.join(WWW, 'index.html'),
  '/preview.html': 'preview.html',
  '/\u043f\u0440\u0435\u0432\u044c\u044e.html': 'preview.html',
  '/\u043f\u0440\u0435\u0432\u044c\u044e': 'preview.html'
};

http.createServer(function (req, res) {
  var pathname = new URL(req.url, 'http://localhost').pathname;
  try { pathname = decodeURIComponent(pathname); } catch (e) {}

  if (pathname.indexOf('/locales/') === 0) {
    var rel = pathname.replace(/^\/locales\//, '');
    if (!/^[a-zA-Z0-9_-]+\.json$/.test(rel)) {
      res.writeHead(400, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Bad request');
      return;
    }
    var localeFile = path.join(WWW, 'locales', rel);
    fs.readFile(localeFile, function (err, data) {
      if (err) {
        res.writeHead(404, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({ error: 'not found' }));
        return;
      }
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
      res.end(data);
    });
    return;
  }

  var target = routes[pathname];
  if (!target) {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Not found');
    return;
  }
  var fullPath = path.isAbsolute(target) ? target : path.join(__dirname, target);
  fs.readFile(fullPath, function (err, data) {
    if (err) {
      res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Read error');
      return;
    }
    res.writeHead(200, {
      'Content-Type': fullPath.endsWith('.html') ? 'text/html; charset=utf-8' : 'text/plain; charset=utf-8',
      'Cache-Control': 'no-store'
    });
    res.end(data);
  });
}).listen(process.env.PORT || 3000, '0.0.0.0');
