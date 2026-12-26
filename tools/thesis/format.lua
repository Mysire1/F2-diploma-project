local function styled(style, block)
  return pandoc.Div({ block }, pandoc.Attr("", {}, { ["custom-style"] = style }))
end

function Link(link)
  if link.target:match("^https?://") then
    return link
  end
  return link.content
end

function RawInline(raw)
  if raw.format:match("html") and raw.text:match("^<br") then
    return pandoc.LineBreak()
  end
end

function Para(para)
  local text = pandoc.utils.stringify(para)
  if text:match("^Таблиця %d") or text:match("^Лістинг %d") then
    return styled("Table Caption", para)
  end
  if text:match("^Рисунок %d") then
    return styled("Figure Caption", para)
  end
  if #para.content == 1 and para.content[1].t == "Image" then
    return styled("Figure Image", para)
  end
end

local function table_text(row)
  for _, cell in ipairs(row.cells) do
    local blocks = pandoc.Blocks({})
    for _, block in ipairs(cell.contents) do
      blocks:insert(block.t == "Plain" and pandoc.Para(block.content) or block)
    end
    cell.contents = { pandoc.Div(blocks, pandoc.Attr("", {}, { ["custom-style"] = "Table Text" })) }
  end
end

local function longest_word(text)
  local longest = 0
  for word in text:gmatch("%S+") do
    longest = math.max(longest, utf8.len(word) or #word)
  end
  return longest
end

function Table(tbl)
  local columns = #tbl.colspecs
  local weight = {}
  for i = 1, columns do
    weight[i] = 9
  end
  local function measure(row)
    for i, cell in ipairs(row.cells) do
      local text = pandoc.utils.stringify(cell.contents)
      local length = utf8.len(text) or #text
      weight[i] = math.max(weight[i], math.min(length, 90) ^ 0.5 * 1.5 + math.min(longest_word(text), 18))
    end
  end
  for _, row in ipairs(tbl.head.rows) do
    measure(row)
    table_text(row)
  end
  for _, body in ipairs(tbl.bodies) do
    for _, row in ipairs(body.body) do
      measure(row)
      table_text(row)
    end
  end
  local total = 0
  for i = 1, columns do
    total = total + weight[i]
  end
  for i = 1, columns do
    tbl.colspecs[i] = { tbl.colspecs[i][1], weight[i] / total }
  end
  return { tbl, styled("Table Gap", pandoc.Para({ pandoc.Str("\u{a0}") })) }
end
