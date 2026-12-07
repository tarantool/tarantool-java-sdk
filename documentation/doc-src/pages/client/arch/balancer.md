---
title: Балансировка
---

## Балансировщики

`Балансировщик` - компонент `TarantoolClient`, который предназначен для распределения запросов
между узлами Tarantool.

### Концепция

Абстракция балансировщика в `Tarantool Java EE` представлена интерфейсом `TarantoolBalancer`.
Рассмотрим принцип работы балансировки в Java-клиенте:

<figure markdown="span" id="balancer">
<figcaption>Работа балансировщика</figcaption>
![](../../../assets/drawio/client/balancer.drawio)
</figure>  

1. Программист выполняется запрос через API высокоуровневых клиентов (`TarantoolClient`,
   `TarantoolCrudClient` или `TarantoolBoxClient`)
2. Высокоуровневый клиент запрашивает соединение для выполнения запроса у `TarantoolBalancer`
3. Балансировщик, используя свою логику, запрашивает у пула соединений (`IProtoClientPool`)
   доступный узел. Доступность узлов определяется с помощью механизма [heartbeat](heartbeat.md)
4. Пул соединений возвращает доступное соединение балансировщику
5. Балансировщик предоставляет высокоуровневому клиенту соединение
6. Высокоуровневый клиент выполняет запрос через предоставленное соединение
7. Высокоуровневый клиент возвращает в вызывающий код `CompletableFuture<?>` с результатом

???+ warning "Важно"

    Фактическое подключения к узлу по выбранному соединению происходит при первом выборе.

    Если соединение недоступно, балансировщик попытается выбрать следующее из доступных. Если нет 
    ни одного доступного соединения клиент выбросит исключение `NoAvailableClientsException`.

### Доступные реализации по умолчанию

По умолчанию доступны следующие типы балансировщиков:

#### TarantoolRoundRobinBalancer

<figure markdown="span" id="round-robin-balancer">
<figcaption>Работа балансировщика</figcaption>
![](../../../assets/drawio/client/round-robin.drawio)
</figure> 

Данная реализация интерфейса `TarantoolBalancer` выполняет выбор соединений по следующему
алгоритму:

1. Выбор группы подключений, с которой начинается балансировка (порядок не детерминирован).
2. Выбор соединения в группе производится по порядку с первого до последнего.
3. После последнего соединения в текущей группе балансировщик переходит на соединения, относящиеся к
   другой группе.

#### TarantoolDistributingRoundRobinBalancer

<figure markdown="span" id="round-robin-balancer">
<figcaption>Работа балансировщика</figcaption>
![](../../../assets/drawio/client/distributing-round-robin.drawio)
</figure>  

Данная реализация интерфейса `TarantoolBalancer` выполняет выбор соединений по следующему
алгоритму:

1. Выбор группы подключений, с которой начинается балансировка (порядок не детерминирован).
2. Выбор первого соединения в первой группе.
3. Переход к следующей группе и выбор первого соединений.
4. Повторять п.3, выбирая в группе следующее соединение.

### Настройка балансировки клиента

Для того чтобы настроить балансировку в клиенте, воспользуйтесь API `TarantoolFactory`, например:

```java
final TarantoolCrudClient crudClient = TarantoolFactory.crud()
    .withBalancer(ctx -> new TarantoolRoundRobinBalancer(ctx.pool()))
    //... прочие настройки
    .build();
```

Метод `withBalancer(...)` принимает фабрику балансировщика — функцию, которая создаёт экземпляр
`TarantoolBalancer`. Фабрика вызывается один раз, при создании клиента, и получает контекст
`TarantoolBalancerCtx`, из которого доступны пул соединений (`ctx.pool()`) и таймер
(`ctx.timer()`).

Если нужен один из встроенных балансировщиков, воспользуйтесь готовой фабрикой
`TarantoolBalancer.factoryOf(...)`:

```java
final TarantoolCrudClient crudClient = TarantoolFactory.crud()
    .withBalancer(TarantoolBalancer.factoryOf(TarantoolRoundRobinBalancer.class))
    //... прочие настройки
    .build();
```

???+ warning "Устаревший метод"

    Метод `withBalancerClass(...)`, принимающий класс балансировщика, устарел. Он умеет работать
    только с классами, у которых есть публичный конструктор с единственным аргументом
    `IProtoClientPool`, и поэтому не позволяет задать конструктор с другим набором параметров.
    Используйте `withBalancer(...)`.

### Пользовательские балансировщики

Для того чтобы использовать свой балансировщик, создайте класс, реализующий интерфейс
`TarantoolBalancer`.

С фабрикой балансировщика класс может иметь любой конструктор — фабрика вызывает его при создании
клиента:

```java
final class MyBalancer implements TarantoolBalancer {

  private final IProtoClientPool pool;
  private final Timer timer;

  MyBalancer(IProtoClientPool pool, Timer timer) {
    this.pool = pool;
    this.timer = timer;
  }

  //... реализация интерфейса
}

final TarantoolCrudClient crudClient = TarantoolFactory.crud()
    .withBalancer(ctx -> new MyBalancer(ctx.pool(), ctx.timer()))
    //... прочие настройки
    .build();
```

???+ warning "Устаревший способ"

    Если балансировщик задаётся устаревшим методом `withBalancerClass(...)`, то его класс должен
    иметь конструктор по умолчанию и конструктор с сигнатурой
    `public <constructorName>(IProtoClientPool pool) {...}`. Через `withBalancer(...)` это
    ограничение снимается.
