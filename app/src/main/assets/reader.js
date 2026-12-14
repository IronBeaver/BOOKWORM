/* BOOKWORM trusted ES5 engine. No publisher scripts or native JavaScript bridge. */
(function () {
    'use strict';
    var nodes = [], starts = [], total = 0, paged = false, margin = 20, width = 1, height = 1, page = 0, pages = 1;
    function index() {
        nodes = []; starts = []; total = 0;
        var walker = document.createTreeWalker(document.getElementById('bw-content'), NodeFilter.SHOW_TEXT, null, false), n;
        while ((n = walker.nextNode())) { starts.push(total); nodes.push(n); total += n.length; }
    }
    function rangeAt(offset) {
        if (!nodes.length) return null;
        offset = Math.max(0, Math.min(total - 1, offset));
        var i = 0;
        while (i + 1 < starts.length && starts[i + 1] <= offset) i++;
        var r = document.createRange(), pos = Math.min(nodes[i].length, offset - starts[i]);
        r.setStart(nodes[i], pos); r.setEnd(nodes[i], Math.min(nodes[i].length, pos + 1)); return r;
    }
    function anchor() {
        var r, i, x, y;
        // A caret in the top visible text line gives a stable character anchor, not a pixel offset.
        if (document.caretRangeFromPoint) {
            for (y = margin + 2; y < Math.min(height, margin + 120); y += 12) {
                for (x = margin + 2; x < Math.max(margin + 3, width - margin); x += 24) {
                    r = document.caretRangeFromPoint(x, y);
                    if (r && r.startContainer.nodeType === 3 && /\S/.test(r.startContainer.nodeValue)) {
                        i = nodes.indexOf(r.startContainer);
                        if (i >= 0) return starts[i] + r.startOffset;
                    }
                }
            }
        }
        for (i = 0; i < nodes.length; i++) {
            if (!/\S/.test(nodes[i].nodeValue)) continue;
            r = document.createRange(); r.selectNodeContents(nodes[i]);
            var rects = r.getClientRects(), j;
            for (j = 0; j < rects.length; j++) if (rects[j].right > 0 && rects[j].left < width && rects[j].bottom > 0 && rects[j].top < height) return starts[i];
        }
        return total;
    }
    function position() {
        var offset = anchor();
        return {offset: offset, fraction: total ? offset / total : 0, page: page + 1, pages: pages};
    }
    // Keep the native viewport stationary. WebView focus or selection scrolling
    // must not change the origin of the current column between turns.
    function showPage() {
        document.getElementById('bw-content').style.left = (-page * width) + 'px';
    }
    function go(offset, fragment) {
        var element = fragment ? document.getElementById('pub-' + fragment) : null;
        var r = element ? element.getBoundingClientRect() : null;
        if (!r) { var range = rangeAt(offset < 0 ? total - 1 : offset); r = range ? range.getBoundingClientRect() : {left: 0, top: 0}; }
        if (paged) {
            page = Math.max(0, Math.min(pages - 1, offset < 0 && !fragment ? pages - 1 : Math.floor((r.left + window.pageXOffset) / width)));
            showPage();
        } else if (offset === 0 && !fragment) window.scrollTo(0, 0);
        else window.scrollTo(0, offset < 0 && !fragment ? document.body.scrollHeight : Math.max(0, r.top + window.pageYOffset - margin));
        return position();
    }
    // Siblings stay outside the text index, even when a section has no text.
    function navigation(main, previous, title) {
        if (typeof title !== 'string') return;
        var link = document.createElement('a'), detail;
        link.href = 'https://navigation.invalid/' + (previous ? 'previous' : 'next');
        link.style.cssText = 'display:block;box-sizing:border-box;text-align:center;text-decoration:none;' +
            'padding:1em .7em;min-height:48px;font:inherit;line-height:1.4;margin:0 ' + margin +
            'px;border-' + (previous ? 'bottom' : 'top') + ':1px solid currentColor;';
        link.textContent = (previous ? '\u2191 Previous ' : '\u2193 Next ') + (title ? 'chapter' : 'section');
        if (title) {
            detail = document.createElement('small');
            detail.style.cssText = 'display:block;margin-top:.25em;font-size:.85em;';
            detail.textContent = title;
            link.appendChild(detail);
        }
        main.parentNode.insertBefore(link, previous ? main : main.nextSibling);
    }
    // Ranges share the exact node order used by reading positions. Never insert user HTML.
    function selection() {
        var sel = window.getSelection(), main = document.getElementById('bw-content');
        if (!sel || !sel.rangeCount || sel.isCollapsed) return null;
        var r = sel.getRangeAt(0), before = document.createRange();
        if (!main.contains(r.startContainer) || !main.contains(r.endContainer)) return null;
        before.selectNodeContents(main);
        before.setEnd(r.startContainer, r.startOffset);
        var quote = r.toString();
        if (!quote.trim() || quote.length > 8192) return null;
        return {offset: before.toString().length, quote: quote};
    }
    function paint(main, marks) {
        if (!marks || !marks.length) return;
        var colors = ['#ffdc76','#91e3bb','#9ad9ff','#ffb5c6','#ffc778'];
        var raw = main.textContent, spans = [], i, j, m, end;
        for (i=0; i<marks.length; i++) {
            m=marks[i]; end=m[0]+m[1].length;
            if (m[0]>=0 && m[1] && raw.slice(m[0],end)===m[1]) spans.push([m[0],end,m[2]]);
        }
        if (!spans.length) return;
        spans.sort(function(a,b){return a[0]-b[0];});
        index();
        var active=[], k=0;
        for (i=0; i<nodes.length; i++) {
            var node=nodes[i], start=starts[i], stop=start+node.length;
            while (k<spans.length && spans[k][0]<stop) active.push(spans[k++]);
            active=active.filter(function(a){return a[1]>start;});
            if (!active.length || !node.length) continue;
            var cuts=[start,stop], out=document.createDocumentFragment();
            for (j=0; j<active.length; j++) {
                cuts.push(Math.max(start,active[j][0]),Math.min(stop,active[j][1]));
            }
            cuts.sort(function(a,b){return a-b;});
            for (var c=1; c<cuts.length; c++) {
                var a=cuts[c-1], b=cuts[c], color=-1;
                if (a===b) continue;
                for (j=0; j<active.length; j++) {
                    m=active[j];
                    if (m[0]<=a && a<m[1]) { color=m[2]; if (color===4) break; }
                }
                var part=document.createTextNode(node.data.slice(a-start,b-start));
                if (color>=0) {
                    var wrap=document.createElement('span');
                    wrap.style.cssText='background:'+colors[color]+'!important;color:#151515!important;';
                    wrap.appendChild(part); out.appendChild(wrap);
                } else out.appendChild(part);
            }
            node.parentNode.replaceChild(out,node);
        }
    }
    window.BW = {
        selection: selection,
        init: function (isPaged, inset, offset, fragment, previous, next, marks, finish) {
            paged = isPaged; margin = inset; width = Math.max(1, window.innerWidth); height = Math.max(1, window.innerHeight);
            var main = document.getElementById('bw-content');
            paint(main, marks);
            if (paged) {
                document.documentElement.style.overflow = 'hidden'; document.body.style.overflow = 'hidden';
                document.body.style.width = width + 'px'; document.body.style.height = height + 'px';
                main.style.position = 'fixed'; main.style.top = '0'; main.style.left = '0';
                main.style.padding = '0'; main.style.margin = margin + 'px';
                main.style.width = Math.max(1, width - 2 * margin) + 'px'; main.style.height = Math.max(1, height - 2 * margin) + 'px';
                main.style.webkitColumnWidth = Math.max(1, width - 2 * margin) + 'px';
                main.style.webkitColumnGap = (2 * margin) + 'px'; main.style.webkitColumnFill = 'auto';
                main.style.columnWidth = main.style.webkitColumnWidth; main.style.columnGap = main.style.webkitColumnGap; main.style.columnFill = 'auto';
                pages = Math.max(1, Math.ceil((main.scrollWidth + 2 * margin) / width));
            }
            if (!paged) {
                navigation(main, true, previous);
                navigation(main, false, next);
                if (finish && next === null) {
                    navigation(main, false, '');
                    main.nextSibling.href='https://navigation.invalid/finish';
                    main.nextSibling.textContent='Mark as finished';
                }
            }
            index();
            var touchOptions = false;
            try {
                var probe = Object.defineProperty({}, 'passive', { get: function () { touchOptions = {passive: false}; return false; } });
                var noop = function () {};
                window.addEventListener('bw-passive-probe', noop, probe);
                window.removeEventListener('bw-passive-probe', noop, probe);
            } catch (unsupported) { /* Older WebViews use the boolean capture argument. */ }
            document.addEventListener('touchmove', function (event) {
                if (!paged || !event.cancelable) return;
                var selected = window.getSelection ? window.getSelection() : null;
                if (selected && selected.rangeCount && !selected.isCollapsed) return;
                event.preventDefault();
            }, touchOptions);
            return go(offset, fragment);
        },
        position: position,
        turn: function (direction) {
            if (!paged) { window.scrollBy(0, direction * height * 0.85); return {boundary: 0}; }
            if (page + direction < 0 || page + direction >= pages) return {boundary: direction};
            page += direction; showPage(); return {boundary: 0};
        }
    };
}());
